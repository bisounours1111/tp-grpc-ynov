# TP gRPC — Microservices Spring Boot 4.2

Énoncé : [TP-gRPC-Spring-enonce-v1.1.md](TP-gRPC-Spring-enonce-v1.1.md)

| Projet | Rôle | Port |
|---|---|---|
| `shop-proto` | Contrats `.proto` compilés en jar (`com.ynov.shop:shop-proto`) | — |
| `catalog-service` | Référentiel produits | 9091 |
| `inventory-service` | Stock, réservations, réapprovisionnement | 9092 |
| `order-service` | Commandes (serveur gRPC + client de catalog/inventory) | 9093 |

Stack : JDK 21+, Spring Boot 4.2.0 (support gRPC natif `spring-boot-starter-grpc-*`), grpc-java 1.84, protobuf 4.36.

## Construire et tester

```bash
mvn -f shop-proto install          # publie les contrats dans le dépôt Maven local
mvn verify                         # ou : tout d'un coup depuis la racine (agrégateur)
```

Chaque service se teste aussi seul (`cd order-service && mvn verify`). Les tests d'intégration (`*IT`, lancés par
failsafe) utilisent `@AutoConfigureTestGrpcTransport` : serveur et canaux **in-process**, aucun port ouvert.
`order-service` est testé **sans** catalog ni inventory : des doubles (`FakeCatalog`, `FakeInventory`) sont
exposés sur le serveur in-process, vers lequel le transport de test redirige aussi les canaux clients.

## Démarrer

```bash
java -jar catalog-service/target/catalog-service-1.0.0.jar
java -jar inventory-service/target/inventory-service-1.0.0.jar
java -jar order-service/target/order-service-1.0.0.jar
```

Configuration de `order-service` (`application.properties`, surchargeable par variable d'environnement) :

| Propriété | Défaut | Variable |
|---|---|---|
| `spring.grpc.client.channel.catalog.target` | `localhost:9091` | `CATALOG_TARGET` |
| `spring.grpc.client.channel.inventory.target` | `localhost:9092` | `INVENTORY_TARGET` |
| `shop.clients.timeout` | `2s` | `CLIENTS_TIMEOUT` |

Catalogue artificiellement lent : `java -jar catalog-service/target/catalog-service-1.0.0.jar --catalog.artificial-latency=3s`

## Recette

Services démarrés dans leur état initial, puis :

```bash
./recette.sh
```

Le script enchaîne les 11 scénarios avec `grpcurl` (découverte par réflexion, sans `.proto`). Les scénarios 10 et 11
arrêtent puis relancent le catalogue.

## Choix de conception

**Contrats** (`shop-proto/src/main/proto/shop/<domaine>/v1/`)
- Un fichier par domaine + `common/v1/common.proto` (`Money`, `ItemLine`), packages versionnés `shop.<domaine>.v1`.
- `Money` = `int64 amount_cents` + `currency` : aucun flottant (32,90 € → 3290).
- Les services dépendent de `shop-proto` via la propriété `shop-proto.version` : publier une nouvelle version des
  contrats (ajout de champs rétro-compatibles) ne demande aucune modification de code. Exemple : la 1.1.0 ajoute
  `ReserveRequest.reservation_id` et `ReleaseReservationResponse.released` sans renuméroter aucun champ.

**catalog-service**
- `LoggingServerInterceptor` (`@GlobalServerInterceptor`) trace méthode, code et durée de chaque appel, sans toucher au
  code métier. Même intercepteur dans les 3 services.
- La latence artificielle est aussi un intercepteur, activé seulement si `catalog.artificial-latency` est renseigné.

**inventory-service**
- Réservation atomique via `ConcurrentHashMap.compute` : vérification + décrément sans fenêtre de concurrence, donc
  jamais de stock négatif (testé avec 50 réservations simultanées sur 20 unités → exactement 20 succès).
- `Restock` (client streaming) valide toutes les lignes puis applique en fin de flux : tout ou rien. Les volumes qui
  dépasseraient la capacité d'un `int32` sont refusés (`INVALID_ARGUMENT`) au lieu de rendre le stock négatif.
- `GetStock` renvoie 0 pour une référence inconnue ou vide.
- Réservations **idempotentes** sur une clé choisie par l'appelant (`ReserveRequest.reservation_id`) : rejouer une clé
  ne réserve pas deux fois. `ReleaseReservation` est idempotent aussi, et une clé annulée avant l'arrivée de sa
  réservation est marquée : la réservation tardive est refusée (`ABORTED`).

**order-service**
- Toutes les lignes sont vérifiées au catalogue **avant** toute réservation ; puis réservation ligne à ligne sous la
  clé `<orderId>:<n° de ligne>`. Au premier échec, **toutes les clés tentées** sont annulées, y compris celle de la
  ligne en échec : sur un timeout, inventory a pu réserver sans que la réponse arrive. Une commande non servable ne
  réserve donc rien, même si inventory répond trop tard.
- Limite connue : si inventory est injoignable pendant l'annulation, l'échec est seulement journalisé (il faudrait
  une file de reprise).
- Chaque appel sortant a une deadline (`shop.clients.timeout`, 2 s par défaut), essais compris.
- Sur `UNAVAILABLE`, la temporisation de reconnexion du canal est réinitialisée et l'appel retenté une fois
  (`RemoteCaller`) : sinon, juste après le redémarrage d'un service, gRPC renvoie encore `UNAVAILABLE` pendant
  plusieurs secondes alors que le service répond. Rejouer est sans risque (lecture ou opérations idempotentes).
- `customer_id` est facultatif (l'énoncé ne prévoit aucune erreur à son sujet).
- Une erreur distante garde son code gRPC d'origine ; le service en cause est dans la description
  (`[catalog-service] ...`) et dans le trailer `x-error-source`.
- `CreateOrders` (bidirectionnel) : un `CreateOrderResult` par demande, avec son `index` et soit la commande soit une
  `OrderError` (code, message, source) ; une erreur n'interrompt pas le flux.
