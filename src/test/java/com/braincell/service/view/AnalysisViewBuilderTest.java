package com.braincell.service.view;

import com.braincell.fixtures.ShopFixture;
import com.braincell.model.architecture.ArchitectureModel;
import com.braincell.model.architecture.ComponentKind;
import com.braincell.model.view.*;
import com.braincell.service.architecture.ArchitectureAnalyzer;
import com.braincell.service.source.ConfigIndex;
import com.braincell.service.source.JavaSourceIndex;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class AnalysisViewBuilderTest {

    private static final ShopFixture SHOP = new ShopFixture();
    private static final AnalysisViews VIEWS = new AnalysisViewBuilder()
            .build(SHOP.architecture, SHOP.files, SHOP.config, SHOP.modules, null);

    @Test
    void groupsEndpointFlowsByControllerDownToTheEntities() {
        assertThat(VIEWS.endpointFlows()).singleElement()
                .satisfies(c -> assertThat(c.controllerName()).isEqualTo("OrderController"));

        EndpointFlow create = flow("POST /api/orders");
        assertThat(create.components()).containsExactly(
                "com.shop.web.OrderController", "com.shop.service.OrderServiceImpl",
                "com.shop.repository.CustomerRepository", "com.shop.repository.OrderRepository");
        assertThat(create.entities()).containsExactly("com.shop.domain.Customer", "com.shop.domain.Order");

        // controller -> service -> [findCustomer -> CustomerRepository, OrderRepository.save, toResponse]
        FlowNode root = create.flow();
        assertThat(root.componentKind()).isEqualTo(ComponentKind.CONTROLLER);
        FlowNode service = root.calls().getFirst();
        assertThat(service.method()).isEqualTo("create(OrderRequest)");
        assertThat(service.calls()).extracting(FlowNode::method)
                .containsExactly("findCustomer(String)", "save(..)", "toResponse(Order)");
        FlowNode repository = service.calls().getFirst().calls().getFirst();
        assertThat(repository.componentKind()).isEqualTo(ComponentKind.REPOSITORY);
        assertThat(repository.entities()).containsExactly("com.shop.domain.Customer");
    }

    @Test
    void buildsTheDataLayerSection() {
        DataLayerView dataLayer = VIEWS.dataLayer();
        assertThat(dataLayer.entities()).extracting(e -> e.name()).containsExactlyInAnyOrder("BaseEntity", "Order", "Customer");
        assertThat(dataLayer.sqlFiles()).containsExactly(
                new SqlFile("src/main/resources/db/migration/V1__init.sql", "FLYWAY_MIGRATION"));
        assertThat(dataLayer.jdbcDrivers()).containsExactly("org.postgresql:postgresql:42.7.11");

        assertThat(dataLayer.datasources())
                .extracting(DatasourceConfig::profile, DatasourceConfig::url, DatasourceConfig::username, DatasourceConfig::ddlAuto)
                .contains(
                        tuple(null, "jdbc:postgresql://localhost:5432/shop", "shop", "update"),
                        tuple("prod", "jdbc:postgresql://admin:****@db.prod:5432/shop", null, null));

        EntityUsage order = dataLayer.entityUsage().stream()
                .filter(u -> u.entityId().equals("com.shop.domain.Order")).findFirst().orElseThrow();
        assertThat(order.repositories()).containsExactly("com.shop.repository.OrderRepository");
        assertThat(order.endpoints()).containsExactly("GET /api/orders/{id}", "POST /api/orders");
    }

    @Test
    void omitsTheDependenciesSectionWithoutMavenModules() {
        AnalysisViews views = new AnalysisViewBuilder().build(SHOP.architecture, SHOP.files, SHOP.config, List.of(), null);
        assertThat(views.dependencies()).isNull();
        assertThat(VIEWS.dependencies().modules()).hasSize(1);
    }

    @Test
    void resolvesTheEntityOfRepositoryInterfacesWithSeveralImplementations() {
        JavaSourceIndex index = JavaSourceIndex.fromSources(Map.of(
                "OwnerRepository.java", "package demo; public interface OwnerRepository { Owner findById(int id); }",
                "JdbcOwnerRepository.java", """
                        package demo;
                        @Repository @Profile("jdbc")
                        public class JdbcOwnerRepository implements OwnerRepository { public Owner findById(int id) { return null; } }
                        """,
                "SpringDataOwnerRepository.java", """
                        package demo;
                        @Profile("spring-data-jpa")
                        public interface SpringDataOwnerRepository extends OwnerRepository, Repository<Owner, Integer> {}
                        """,
                "Owner.java", "package demo; @Entity public class Owner { @Id Integer id; }",
                "OwnerController.java", """
                        package demo;
                        @RestController
                        public class OwnerController {
                            private final OwnerRepository owners;
                            OwnerController(OwnerRepository owners) { this.owners = owners; }
                            @GetMapping("/owners/{id}") Owner get(@PathVariable int id) { return owners.findById(id); }
                        }
                        """));
        ArchitectureModel architecture = new ArchitectureAnalyzer().analyze(index);

        AnalysisViews views = new AnalysisViewBuilder().build(architecture, List.of(), ConfigIndex.fromContent(Map.of()),
                List.of(), null);

        EndpointFlow get = views.endpointFlows().getFirst().endpoints().getFirst();
        FlowNode repository = get.flow().calls().getFirst();
        assertThat(repository.componentId()).isEqualTo("demo.OwnerRepository");
        assertThat(repository.implementations())
                .containsExactlyInAnyOrder("demo.JdbcOwnerRepository", "demo.SpringDataOwnerRepository");
        assertThat(repository.entities()).containsExactly("demo.Owner");
        assertThat(get.entities()).containsExactly("demo.Owner");
    }

    private EndpointFlow flow(String endpointId) {
        return VIEWS.endpointFlows().stream()
                .flatMap(c -> c.endpoints().stream())
                .filter(e -> e.endpointId().equals(endpointId))
                .findFirst()
                .orElseThrow();
    }
}
