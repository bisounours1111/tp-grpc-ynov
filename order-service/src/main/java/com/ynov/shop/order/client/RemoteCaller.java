package com.ynov.shop.order.client;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import io.grpc.ConnectivityState;
import io.grpc.Deadline;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.AbstractBlockingStub;

/**
 * Exécute un appel vers un autre service :
 * <ul>
 * <li>une seule deadline pour tout l'appel ({@code shop.clients.timeout}, 2 s par défaut), essais compris ;</li>
 * <li>sur {@code UNAVAILABLE}, la temporisation de reconnexion du canal est réinitialisée ; si la connexion se
 * rétablit vite (au plus {@value #RECONNECT_WAIT_MS} ms), l'appel est retenté <b>une</b> fois, sinon
 * {@code UNAVAILABLE} est renvoyé. Sans cela, après le redémarrage d'un service, gRPC attend la fin de sa temporisation (jusqu'à
 * 2 min) avant de se reconnecter et renvoie {@code UNAVAILABLE} alors que le service répond déjà. Les appels sont
 * rejouables sans risque : lecture, ou réservation/annulation idempotentes sur leur clé ;</li>
 * <li>toute erreur est convertie en {@link RemoteServiceException} (code d'origine + service en cause).</li>
 * </ul>
 */
public class RemoteCaller<S extends AbstractBlockingStub<S>> {

    static final long RECONNECT_WAIT_MS = 500;

    private final String source;

    private final ManagedChannel channel;

    private final S stub;

    private final Duration timeout;

    public RemoteCaller(String source, ManagedChannel channel, Function<ManagedChannel, S> stubFactory,
            Duration timeout) {
        this.source = source;
        this.channel = channel;
        this.stub = stubFactory.apply(channel);
        this.timeout = timeout;
    }

    public <R> R call(Function<S, R> rpc) {
        Deadline deadline = Deadline.after(this.timeout.toMillis(), TimeUnit.MILLISECONDS);
        try {
            return rpc.apply(this.stub.withDeadline(deadline));
        }
        catch (StatusRuntimeException ex) {
            if (ex.getStatus().getCode() != Status.Code.UNAVAILABLE || deadline.isExpired()) {
                throw new RemoteServiceException(this.source, ex.getStatus());
            }
        }
        this.channel.resetConnectBackoff();
        if (!awaitReady(deadline)) {
            throw new RemoteServiceException(this.source,
                    Status.UNAVAILABLE.withDescription("service injoignable"));
        }
        try {
            return rpc.apply(this.stub.withDeadline(deadline));
        }
        catch (StatusRuntimeException ex) {
            throw new RemoteServiceException(this.source, ex.getStatus());
        }
    }

    /** Attend que le canal soit connecté, sans dépasser la deadline ni {@link #RECONNECT_WAIT_MS}. */
    private boolean awaitReady(Deadline deadline) {
        long limitNanos = System.nanoTime() + Math.min(deadline.timeRemaining(TimeUnit.NANOSECONDS),
                TimeUnit.MILLISECONDS.toNanos(RECONNECT_WAIT_MS));
        ConnectivityState state = this.channel.getState(true);
        boolean connecting = false;
        while (state != ConnectivityState.READY) {
            if (state == ConnectivityState.SHUTDOWN
                    || (state == ConnectivityState.TRANSIENT_FAILURE && connecting)) {
                return false; // nouvelle tentative de connexion échouée : le service est vraiment arrêté
            }
            connecting |= (state == ConnectivityState.CONNECTING);
            long remaining = limitNanos - System.nanoTime();
            if (remaining <= 0) {
                return false;
            }
            CountDownLatch changed = new CountDownLatch(1);
            this.channel.notifyWhenStateChanged(state, changed::countDown);
            try {
                if (!changed.await(remaining, TimeUnit.NANOSECONDS)) {
                    return false;
                }
            }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
            state = this.channel.getState(false);
        }
        return true;
    }
}
