package com.braincell.service.architecture;

import com.braincell.fixtures.ShopFixture;
import com.braincell.model.architecture.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.braincell.model.architecture.ComponentKind.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class ArchitectureAnalyzerTest {

    private static final ShopFixture SHOP = new ShopFixture();
    private static final String CONTROLLER_ID = "com.shop.web.OrderController";
    private static final String SERVICE_IMPL = "com.shop.service.OrderServiceImpl";
    private static final String ORDER_REPOSITORY = "com.shop.repository.OrderRepository";
    private static final String CUSTOMER_REPOSITORY = "com.shop.repository.CustomerRepository";

    @Test
    void classifiesComponentsByAnnotationInheritanceAndImplementation() {
        assertThat(SHOP.architecture.components())
                .extracting(Component::name, Component::kind, Component::detectedBy)
                .contains(
                        tuple("ShopApplication", APPLICATION, "annotation:@SpringBootApplication"),
                        tuple("OrderController", CONTROLLER, "annotation:@RestController"),
                        tuple("OrderServiceImpl", SERVICE, "annotation:@Service"),
                        tuple("OrderService", SERVICE, "implemented-by:OrderServiceImpl"),
                        tuple("OrderRepository", REPOSITORY, "extends:JpaRepository"),
                        tuple("CustomerRepository", REPOSITORY, "annotation:@Repository"),
                        tuple("Order", ENTITY, "annotation:@Entity"),
                        tuple("BaseEntity", MAPPED_SUPERCLASS, "annotation:@MappedSuperclass"),
                        tuple("SecurityConfig", SECURITY_CONFIGURATION, "annotation:@Configuration+SecurityFilterChain"));
        // DTOs are not Spring components
        assertThat(SHOP.architecture.components()).extracting(Component::name).doesNotContain("OrderRequest");
        assertThat(SHOP.architecture.parseErrors()).isEmpty();
    }

    @Test
    void resolvesInjectionsIncludingLombokAndInterfacesToTheirImplementation() {
        Component controller = SHOP.component("OrderController");
        assertThat(controller.dependsOn()).containsExactly(
                new InjectionRef(SERVICE_IMPL, "com.shop.service.OrderService", "LOMBOK_CONSTRUCTOR", "orderService"));

        Component service = SHOP.component("OrderServiceImpl");
        assertThat(service.dependsOn()).extracting(InjectionRef::componentId, InjectionRef::via)
                .containsExactly(tuple(ORDER_REPOSITORY, "CONSTRUCTOR"), tuple(CUSTOMER_REPOSITORY, "CONSTRUCTOR"));
        assertThat(service.externalDependencies()).containsExactly("JdbcTemplate");
        assertThat(service.usedBy()).extracting(InjectionRef::componentId).containsExactly(CONTROLLER_ID);
        assertThat(service.implementsIds()).containsExactly("com.shop.service.OrderService");
        assertThat(SHOP.component("OrderService").implementedByIds()).containsExactly(SERVICE_IMPL);
    }

    @Test
    void buildsMethodLevelCallsInBothDirections() {
        MethodInfo get = SHOP.method("OrderController", "get(Long)");
        assertThat(get.calls()).extracting(CallRef::methodId)
                .containsExactly(SERVICE_IMPL + "#findOrder(Long)");

        MethodInfo findOrder = SHOP.method("OrderServiceImpl", "findOrder(Long)");
        assertThat(findOrder.calledBy()).extracting(CallRef::methodId, CallRef::componentId)
                .containsExactly(tuple(CONTROLLER_ID + "#get(Long)", CONTROLLER_ID));
        assertThat(findOrder.calls()).extracting(CallRef::methodId).containsExactly(
                ORDER_REPOSITORY + "#findById(..)", SERVICE_IMPL + "#toResponse(Order)");

        MethodInfo findById = SHOP.method("OrderRepository", "findById(..)");
        assertThat(findById.inherited()).isTrue();
        assertThat(findById.calledBy()).extracting(CallRef::methodId)
                .containsExactly(SERVICE_IMPL + "#findOrder(Long)");

        MethodInfo findByEmail = SHOP.method("CustomerRepository", "findByEmail(String)");
        assertThat(findByEmail.inherited()).isFalse();
        assertThat(findByEmail.calledBy()).extracting(CallRef::methodId)
                .containsExactly(SERVICE_IMPL + "#findCustomer(String)");
    }

    @Test
    void extractsEndpointsWithConstantPrefixesArraysAndParameters() {
        assertThat(SHOP.architecture.endpoints()).extracting(Endpoint::id).containsExactly(
                "GET /api/orders/{id}", "POST /api/orders", "GET /api/orders/search", "GET /api/orders/find");

        Endpoint get = SHOP.architecture.endpoints().getFirst();
        assertThat(get.handlerMethodId()).isEqualTo(CONTROLLER_ID + "#get(Long)");
        assertThat(get.parameters()).containsExactly(new EndpointParameter("id", "Long", "PATH"));

        Endpoint create = SHOP.architecture.endpoints().get(1);
        assertThat(create.parameters()).containsExactly(new EndpointParameter("request", "OrderRequest", "BODY"));
        assertThat(create.securityAnnotations()).containsExactly("@PreAuthorize(hasRole('USER'))");

        Endpoint search = SHOP.architecture.endpoints().get(2);
        assertThat(search.parameters()).containsExactly(new EndpointParameter("status", "String", "QUERY"));
    }

    @Test
    void readsEntitiesWithInheritedFieldsColumnsAndAssociations() {
        EntityInfo order = SHOP.architecture.entities().stream()
                .filter(e -> e.name().equals("Order")).findFirst().orElseThrow();
        assertThat(order.table()).isEqualTo("orders");
        assertThat(order.superclassId()).isEqualTo("com.shop.domain.BaseEntity");
        assertThat(order.idField()).isEqualTo("id");
        assertThat(order.idType()).isEqualTo("Long");
        assertThat(order.fields()).extracting(EntityField::name, EntityField::column, EntityField::nullable, EntityField::declaredIn)
                .containsExactly(
                        tuple("id", "id", null, "com.shop.domain.BaseEntity"),
                        tuple("customer", "customer_id", null, "com.shop.domain.Order"),
                        tuple("total", "total_amount", false, "com.shop.domain.Order"),
                        tuple("status", "status", null, "com.shop.domain.Order"));
        assertThat(order.associations()).containsExactly(new EntityAssociation(
                "customer", "MANY_TO_ONE", "Customer", "com.shop.domain.Customer", null, true));

        EntityInfo customer = SHOP.architecture.entities().stream()
                .filter(e -> e.name().equals("Customer")).findFirst().orElseThrow();
        assertThat(customer.table()).isEqualTo("customer");
        assertThat(customer.associations()).containsExactly(new EntityAssociation(
                "orders", "ONE_TO_MANY", "Order", "com.shop.domain.Order", "customer", false));
    }

    @Test
    void readsRepositoriesWithTheirEntityAndQueries() {
        assertThat(SHOP.architecture.repositories())
                .extracting(JpaRepositoryInfo::componentId, JpaRepositoryInfo::entityId, JpaRepositoryInfo::idType,
                        JpaRepositoryInfo::baseInterface)
                .containsExactlyInAnyOrder(
                        tuple(ORDER_REPOSITORY, "com.shop.domain.Order", "Long", "JpaRepository"),
                        tuple(CUSTOMER_REPOSITORY, "com.shop.domain.Customer", "Long", "CrudRepository"));

        List<RepositoryQuery> customerQueries = SHOP.architecture.repositories().stream()
                .filter(r -> r.componentId().equals(CUSTOMER_REPOSITORY)).findFirst().orElseThrow().queries();
        assertThat(customerQueries).extracting(RepositoryQuery::method, RepositoryQuery::kind, RepositoryQuery::query)
                .containsExactly(
                        tuple("findByEmail", "DERIVED", null),
                        tuple("findVip", "NATIVE", "select * from customer where vip = true"));
    }

    @Test
    void summarizesRelationsForGraphs() {
        assertThat(SHOP.architecture.relations()).extracting(Relation::from, Relation::to, Relation::type)
                .contains(
                        tuple(CONTROLLER_ID, SERVICE_IMPL, "INJECTS"),
                        tuple(CONTROLLER_ID, SERVICE_IMPL, "CALLS"),
                        tuple(SERVICE_IMPL, "com.shop.service.OrderService", "IMPLEMENTS"),
                        tuple(SERVICE_IMPL, ORDER_REPOSITORY, "CALLS"),
                        tuple(ORDER_REPOSITORY, "com.shop.domain.Order", "MANAGES_ENTITY"),
                        tuple("com.shop.domain.Order", "com.shop.domain.Customer", "ASSOCIATION"),
                        tuple("com.shop.domain.Order", "com.shop.domain.BaseEntity", "EXTENDS"));
        assertThat(SHOP.architecture.summary().endpoints()).isEqualTo(4);
        assertThat(SHOP.architecture.summary().entities()).isEqualTo(2);
    }
}
