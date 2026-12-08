package com.ynov.shop.order.grpc;

import java.util.concurrent.atomic.AtomicInteger;

import com.ynov.shop.order.service.OrderService;
import com.ynov.shop.order.v1.CreateOrderRequest;
import com.ynov.shop.order.v1.CreateOrderResult;
import com.ynov.shop.order.v1.GetOrderRequest;
import com.ynov.shop.order.v1.Order;
import com.ynov.shop.order.v1.OrderServiceGrpc;
import io.grpc.stub.StreamObserver;
import org.springframework.grpc.server.service.GrpcService;

@GrpcService
public class OrderGrpcService extends OrderServiceGrpc.OrderServiceImplBase {

    private final OrderService orders;

    public OrderGrpcService(OrderService orders) {
        this.orders = orders;
    }

    @Override
    public void createOrder(CreateOrderRequest request, StreamObserver<Order> responseObserver) {
        try {
            responseObserver.onNext(this.orders.create(request));
            responseObserver.onCompleted();
        }
        catch (RuntimeException ex) {
            responseObserver.onError(OrderErrors.toStatusException(ex));
        }
    }

    @Override
    public void getOrder(GetOrderRequest request, StreamObserver<Order> responseObserver) {
        try {
            responseObserver.onNext(this.orders.get(request.getOrderId()));
            responseObserver.onCompleted();
        }
        catch (RuntimeException ex) {
            responseObserver.onError(OrderErrors.toStatusException(ex));
        }
    }

    @Override
    public StreamObserver<CreateOrderRequest> createOrders(StreamObserver<CreateOrderResult> responseObserver) {
        return new StreamObserver<>() {

            private final AtomicInteger index = new AtomicInteger();

            @Override
            public void onNext(CreateOrderRequest request) {
                // gRPC délivre les messages d'un même flux séquentiellement : l'ordre des résultats suit
                // celui des demandes. Une erreur devient un résultat, le flux continue.
                CreateOrderResult.Builder result = CreateOrderResult.newBuilder().setIndex(this.index.getAndIncrement());
                try {
                    result.setOrder(OrderGrpcService.this.orders.create(request));
                }
                catch (RuntimeException ex) {
                    result.setError(OrderErrors.toOrderError(ex));
                }
                responseObserver.onNext(result.build());
            }

            @Override
            public void onError(Throwable t) {
                // Flux annulé par le client : rien à renvoyer.
            }

            @Override
            public void onCompleted() {
                responseObserver.onCompleted();
            }
        };
    }
}
