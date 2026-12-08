package com.ynov.shop.catalog;

import java.util.ArrayList;
import java.util.List;

import com.ynov.shop.catalog.v1.CatalogServiceGrpc;
import com.ynov.shop.catalog.v1.CatalogServiceGrpc.CatalogServiceBlockingStub;
import com.ynov.shop.catalog.v1.Category;
import com.ynov.shop.catalog.v1.GetProductRequest;
import com.ynov.shop.catalog.v1.ListProductsRequest;
import com.ynov.shop.catalog.v1.Product;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.grpc.client.GrpcChannelFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/** Tests d'intégration : serveur gRPC in-process, aucun port réseau ouvert. */
@SpringBootTest
@AutoConfigureTestGrpcTransport
@ExtendWith(OutputCaptureExtension.class)
class CatalogServiceIT {

    @Autowired
    private GrpcChannelFactory channels;

    private CatalogServiceBlockingStub stub;

    @BeforeEach
    void setUp() {
        this.stub = CatalogServiceGrpc.newBlockingStub(this.channels.createChannel("catalog"));
    }

    @Test
    void getProductReturnsKnownProduct() {
        Product product = this.stub.getProduct(GetProductRequest.newBuilder().setSku("BOOK-001").build());
        assertThat(product.getName()).isEqualTo("Clean Architecture");
        assertThat(product.getCategory()).isEqualTo(Category.CATEGORY_BOOK);
        assertThat(product.getPrice().getAmountCents()).isEqualTo(3290);
        assertThat(product.getPrice().getCurrency()).isEqualTo("EUR");
    }

    @Test
    void getProductUnknownSkuIsNotFound() {
        assertThatExceptionOfType(StatusRuntimeException.class)
            .isThrownBy(() -> this.stub.getProduct(GetProductRequest.newBuilder().setSku("NOPE-404").build()))
            .satisfies((ex) -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND));
    }

    @Test
    void getProductBlankSkuIsInvalidArgument() {
        assertThatExceptionOfType(StatusRuntimeException.class)
            .isThrownBy(() -> this.stub.getProduct(GetProductRequest.newBuilder().setSku("  ").build()))
            .satisfies((ex) -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    }

    @Test
    void listProductsWithoutFilterStreamsAllProducts() {
        assertThat(list(ListProductsRequest.getDefaultInstance())).extracting(Product::getSku)
            .containsExactly("BOOK-001", "BOOK-002", "ELEC-001", "ELEC-002", "CLOT-001");
    }

    @Test
    void listProductsFilteredByCategory() {
        assertThat(list(ListProductsRequest.newBuilder().setCategory(Category.CATEGORY_BOOK).build()))
            .extracting(Product::getSku)
            .containsExactly("BOOK-001", "BOOK-002");
        assertThat(list(ListProductsRequest.newBuilder().setCategory(Category.CATEGORY_CLOTHING).build()))
            .extracting(Product::getSku)
            .containsExactly("CLOT-001");
    }

    @Test
    void everyCallIsLogged(CapturedOutput output) {
        this.stub.getProduct(GetProductRequest.newBuilder().setSku("ELEC-001").build());
        assertThatExceptionOfType(StatusRuntimeException.class)
            .isThrownBy(() -> this.stub.getProduct(GetProductRequest.newBuilder().setSku("X").build()));
        assertThat(output).contains("grpc method=shop.catalog.v1.CatalogService/GetProduct status=OK duration=")
            .contains("grpc method=shop.catalog.v1.CatalogService/GetProduct status=NOT_FOUND duration=");
    }

    private List<Product> list(ListProductsRequest request) {
        List<Product> result = new ArrayList<>();
        this.stub.listProducts(request).forEachRemaining(result::add);
        return result;
    }
}
