#!/usr/bin/env bash
# Recette TP gRPC : enchaîne les 11 scénarios de l'énoncé avec grpcurl.
# Prérequis : les 3 services démarrés dans leur état initial (voir README), grpcurl installé.
# Les scénarios 10 et 11 arrêtent puis redémarrent catalog-service (jar dans catalog-service/target).
set -uo pipefail
cd "$(dirname "$0")"

G="grpcurl -plaintext -emit-defaults"
CAT=localhost:9091 INV=localhost:9092 ORD=localhost:9093
CATALOG_JAR=catalog-service/target/catalog-service-1.0.0.jar

step() { printf '\n\033[1;34m=== Scénario %s : %s\033[0m\n' "$1" "$2"; }

step 1 "Découverte des services par réflexion (sans .proto)"
for a in $CAT $INV $ORD; do echo "-- $a"; $G $a list; done

step 2 "Lister les livres"
$G -d '{"category":"CATEGORY_BOOK"}' $CAT shop.catalog.v1.CatalogService/ListProducts | grep '"sku"'

step 3 "Réapprovisionner ELEC-002 (+5, +3) et NEW-001 (+7) en un seul appel"
$G -d '{"sku":"ELEC-002","quantity":5} {"sku":"ELEC-002","quantity":3} {"sku":"NEW-001","quantity":7}' \
  $INV shop.inventory.v1.InventoryService/Restock

step 4 "Commander 2 x BOOK-001 + 1 x ELEC-001"
ORDER=$($G -d '{"customer_id":"alice","lines":[{"sku":"BOOK-001","quantity":2},{"sku":"ELEC-001","quantity":1}]}' \
  $ORD shop.order.v1.OrderService/CreateOrder)
echo "$ORDER"
ORDER_ID=$(echo "$ORDER" | grep '"order_id"' | head -1 | sed -E 's/.*: "([^"]+)".*/\1/')
echo "-- stock BOOK-001 :"; $G -d '{"sku":"BOOK-001"}' $INV shop.inventory.v1.InventoryService/GetStock

step 5 "Relire la commande $ORDER_ID"
READ=$($G -d "{\"order_id\":\"$ORDER_ID\"}" $ORD shop.order.v1.OrderService/GetOrder)
[ "$READ" == "$ORDER" ] && echo "OK : commande identique" || { echo "KO : différente"; echo "$READ"; }

step 6 "Commander une référence inconnue"
$G -d '{"customer_id":"bob","lines":[{"sku":"NOPE-404","quantity":1}]}' $ORD shop.order.v1.OrderService/CreateOrder

step 7 "Commander 1 x BOOK-001 + 5 x BOOK-002"
$G -d '{"customer_id":"carol","lines":[{"sku":"BOOK-001","quantity":1},{"sku":"BOOK-002","quantity":5}]}' \
  $ORD shop.order.v1.OrderService/CreateOrder
echo "-- stock BOOK-001 :"; $G -d '{"sku":"BOOK-001"}' $INV shop.inventory.v1.InventoryService/GetStock

step 8 "Commander sans aucune ligne"
$G -d '{"customer_id":"dave"}' $ORD shop.order.v1.OrderService/CreateOrder

step 9 "Lot : valide, invalide, valide"
$G -d '{"customer_id":"erin","lines":[{"sku":"CLOT-001","quantity":1}]}
       {"customer_id":"erin","lines":[]}
       {"customer_id":"erin","lines":[{"sku":"ELEC-002","quantity":1}]}' \
  $ORD shop.order.v1.OrderService/CreateOrders | grep -E '"index"|"order_id"|"code"|"source"'

restart_catalog() { # $@ : arguments Spring Boot supplémentaires
  pkill -f "$CATALOG_JAR" ; sleep 1
  nohup "${JAVA_BIN:-java}" -jar "$CATALOG_JAR" "$@" > /tmp/catalog-recette.log 2>&1 &
  for _ in $(seq 1 30); do $G $CAT list >/dev/null 2>&1 && return; sleep 0.5; done
}

step 10 "Arrêter le catalogue puis commander"
pkill -f "$CATALOG_JAR"; sleep 1
time $G -d '{"customer_id":"frank","lines":[{"sku":"BOOK-001","quantity":1}]}' $ORD shop.order.v1.OrderService/CreateOrder

step 11 "Catalogue lent (3 s) puis commander"
restart_catalog --catalog.artificial-latency=3s
time $G -d '{"customer_id":"gina","lines":[{"sku":"BOOK-001","quantity":1}]}' $ORD shop.order.v1.OrderService/CreateOrder

echo; echo "Remise du catalogue en mode normal"; restart_catalog
