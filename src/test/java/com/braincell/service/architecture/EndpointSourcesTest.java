package com.braincell.service.architecture;

import com.braincell.model.architecture.ArchitectureModel;
import com.braincell.model.architecture.Endpoint;
import com.braincell.model.architecture.EndpointParameter;
import com.braincell.service.source.JavaSourceIndex;
import com.braincell.service.source.OpenApiSpecs;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class EndpointSourcesTest {

    private static final String GENERATED_CONTROLLER = """
            package demo.web;
            import demo.api.OwnersApi;
            @RestController
            @RequestMapping("/api")
            public class OwnerController implements OwnersApi {
                private final OwnerService service;
                public OwnerController(OwnerService service) { this.service = service; }
                @Override
                public ResponseEntity<OwnerDto> getOwner(Integer ownerId) { return ok(service.find(ownerId)); }
                @Override
                public ResponseEntity<Void> addOwner(OwnerFieldsDto owner) { return ok(); }
            }
            """;

    private static final String SERVICE = """
            package demo.web;
            @Service
            public class OwnerService {
                public OwnerDto find(Integer id) { return null; }
            }
            """;

    @Test
    void inheritsMappingsFromProjectInterfaces() {
        JavaSourceIndex index = JavaSourceIndex.fromSources(Map.of(
                "OrdersApi.java", """
                        package demo;
                        @RequestMapping("/orders")
                        public interface OrdersApi {
                            @GetMapping("/{id}")
                            @PreAuthorize("isAuthenticated()")
                            Order get(@PathVariable("id") Long orderId);
                        }
                        """,
                "OrderController.java", """
                        package demo;
                        @RestController
                        public class OrderController implements OrdersApi {
                            @Override
                            public Order get(Long orderId) { return null; }
                        }
                        """));

        ArchitectureModel model = new ArchitectureAnalyzer().analyze(index);

        assertThat(model.endpoints()).singleElement().satisfies(e -> {
            assertThat(e.id()).isEqualTo("GET /orders/{id}");
            assertThat(e.source()).isEqualTo("INTERFACE");
            assertThat(e.handlerMethodId()).isEqualTo("demo.OrderController#get(Long)");
            assertThat(e.parameters()).containsExactly(new EndpointParameter("id", "Long", "PATH"));
            assertThat(e.securityAnnotations()).containsExactly("@PreAuthorize(isAuthenticated())");
        });
        assertThat(model.warnings()).isEmpty();
    }

    @Test
    void readsEndpointsOfGeneratedInterfacesFromTheOpenApiSpecAndKeepsTheFlow() {
        JavaSourceIndex index = JavaSourceIndex.fromSources(Map.of(
                "OwnerController.java", GENERATED_CONTROLLER, "OwnerService.java", SERVICE));
        OpenApiSpecs specs = OpenApiSpecs.fromContent(Map.of("src/main/resources/openapi.yml", """
                openapi: 3.0.1
                paths:
                  /owners:
                    post:
                      tags: [owner]
                      operationId: addOwner
                      requestBody:
                        content:
                          application/json:
                            schema:
                              $ref: '#/components/schemas/OwnerFields'
                  /owners/{ownerId}:
                    parameters:
                      - $ref: '#/components/parameters/ownerId'
                    get:
                      tags: [owners]
                      operationId: getOwner
                  /vets/{vetId}:
                    get:
                      tags: [vet]
                      operationId: getVet
                components:
                  parameters:
                    ownerId:
                      name: ownerId
                      in: path
                      schema:
                        type: integer
                """));

        ArchitectureModel model = new ArchitectureAnalyzer().analyze(index, specs);

        assertThat(model.endpoints())
                .extracting(Endpoint::id, Endpoint::source, Endpoint::handlerMethodId)
                .containsExactly(
                        tuple("GET /api/owners/{ownerId}", "OPENAPI", "demo.web.OwnerController#getOwner(Integer)"),
                        tuple("POST /api/owners", "OPENAPI", "demo.web.OwnerController#addOwner(OwnerFieldsDto)"));
        assertThat(model.endpoints().getFirst().parameters()).containsExactly(new EndpointParameter("ownerId", "integer", "PATH"));
        assertThat(model.endpoints().get(1).parameters()).containsExactly(new EndpointParameter("body", "OwnerFields", "BODY"));
        // the handler still links to the service
        assertThat(model.components().stream().filter(c -> c.name().equals("OwnerController")).findFirst().orElseThrow()
                .methods().getFirst().calls()).extracting(c -> c.methodId()).containsExactly("demo.web.OwnerService#find(Integer)");
    }

    @Test
    void warnsWhenGeneratedInterfacesHaveNoSpec() {
        JavaSourceIndex index = JavaSourceIndex.fromSources(Map.of(
                "OwnerController.java", GENERATED_CONTROLLER, "OwnerService.java", SERVICE));

        ArchitectureModel model = new ArchitectureAnalyzer().analyze(index);

        assertThat(model.endpoints()).isEmpty();
        assertThat(model.warnings()).singleElement().asString()
                .startsWith("OwnerController implements OwnersApi, not present in the repository");
    }

    @Test
    void namesGeneratedInterfacesAfterTheTag() {
        assertThat(EndpointExtractor.interfaceName("owners")).isEqualTo("OwnersApi");
        assertThat(EndpointExtractor.interfaceName("pet-type")).isEqualTo("PetTypeApi");
        assertThat(EndpointExtractor.interfaceName("user_admin")).isEqualTo("UserAdminApi");
    }
}
