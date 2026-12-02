# BrainCell

Herramienta de análisis estático para proyectos **Java Spring Boot** (MVP de la práctica de Emprendimiento).
Recibe la URL de un repositorio Git, lo clona y construye un modelo del proyecto con:
- los componentes Spring y quién llama a quién, hasta la entidad;
- los endpoints;
- la capa de datos;
- las dependencias Maven y sus vulnerabilidades;
- los hallazgos de seguridad estáticos.

> Última actualización: 2026-11-04

---

## Puntos clave (leer primero)

1. **Nunca se ejecuta código del repositorio analizado.** Los `pom.xml` se *leen* con `maven-model`, el Java
   con JavaParser y el YAML se compone sin instanciar objetos. No se corre `mvn` sobre el clon.
2. **Solo se clonan URLs `https` de hosts permitidos** (`braincell.git.allowed-hosts`), lo que evita SSRF.
   El token es opcional y no se registra en logs.
3. **Cada archivo se lee una sola vez.** `JavaSourceIndex` (Java), `ConfigIndex` (properties/yml) y
   `OpenApiSpecs` se construyen al inicio y los comparten todos los analizadores.
4. **Modelo normalizado + vistas.** Todo tiene un `id` estable (el FQN para clases, `Clase#metodo(Tipos)` para
   métodos y `VERBO /ruta` para endpoints), y las relaciones se guardan por `id`. Las secciones de la UI salen
   ya armadas en `views.*`, y el Score y la documentación se construirán sobre ellas.
5. **Los secretos nunca salen completos.** La evidencia se enmascara (`Su****`) y las URLs con credenciales
   se muestran como `user:****@`.
6. **Vulnerabilidades: OSV.dev. Versiones, POMs padre y BOMs: Maven Central.** Si un servicio externo falla,
   el análisis devuelve un resultado parcial con `warnings`.
7. **Solo se analizan aplicaciones Spring Boot.**
   - **Cuándo un proyecto cuenta como Spring Boot:** cuando su código Java usa Spring Boot de cualquier forma:
     - las anotaciones `@SpringBootApplication`, `@EnableAutoConfiguration` o `@SpringBootConfiguration`;
     - `SpringApplication.run` o `new SpringApplicationBuilder()` (así arranca WebGoat, que no tiene
       `@SpringBootApplication`);
     - cualquier import de `org.springframework.boot`.
   - **Si no cuenta:** `project.springBoot` es `false` y `project.message` trae el mensaje de "no es Spring
     Boot". Solo se devuelven el inventario y las dependencias, y la página web muestra el mensaje destacado.
   - **Búsqueda previa de texto:** antes de parsear se busca texto de Spring Boot en los archivos. Así un
     repositorio que no usa Spring Boot (por ejemplo, guava, con 3.277 clases) se descarta sin leerlo entero.
   - **Codificación:** los archivos se leen de forma tolerante, porque los proyectos antiguos suelen estar en
     ISO-8859-1 y no en UTF-8.
8. **Alcance del MVP:**
   - dependencias directas y las gestionadas por BOM (no transitivas);
   - Gradle se detecta pero no se analiza;
   - el código de `src/test` y `src/androidTest` no forma parte del modelo.
9. **Cómo se valida cada cambio:** con `./mvnw test` **y** con un análisis real de punta a punta (ver [Cómo probar](#cómo-probar)).

---

## Cómo ejecutar

Requisitos: **Java 21**. Maven no hace falta; se usa el wrapper (`mvnw`).

```bash
./mvnw spring-boot:run                                                  # http://localhost:8080
./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=8091   # otro puerto
./mvnw test                                                             # pruebas
```

- **Interfaz web:** `http://localhost:8080/`, con un campo para la URL del repositorio, otro para el token
  opcional y el botón *Analizar*. Por ahora muestra el JSON crudo.
- **API:**

```bash
curl -X POST http://localhost:8080/api/git/analyze \
  -H "Content-Type: application/json" \
  -d '{"repoUrl":"https://github.com/spring-projects/spring-petclinic.git"}'
# repo privado: agregar "accessToken":"<token>"
```

**Respuestas de error:**
- 400 para una URL inválida o no permitida, si el clon falla o si el repositorio supera el tamaño máximo.
- 429 si ya hay un análisis en curso y no se liberó en el tiempo de espera.
- 500 para un error interno, que se registra en el log.

DevTools está activo: al recompilar, la app en ejecución se reinicia sola.

### Despliegue (Render, plan gratuito)

- **Archivos:** el `Dockerfile` compila con Maven y ejecuta el jar sobre un JRE 21, con un usuario sin
  privilegios. El `render.yaml` define el servicio web gratuito.
- **Pasos:**
  1. Subir el repositorio a GitHub.
  2. En Render: **New → Blueprint** (o **Web Service → Docker**) y conectar el repositorio.
  3. Render construye la imagen y publica la URL `https://<servicio>.onrender.com`.
- **Puerto:** la app toma el que asigna Render en la variable `PORT`.
- **Memoria:** la JVM usa como máximo el 70 % de los 512 MB del plan gratuito (`JAVA_OPTS`).
- **Límites para la URL pública:**
  - un análisis a la vez (los demás esperan hasta 60 s);
  - 60 s de timeout de conexión al clonar;
  - repositorios de máximo 300 MB.
- **El servicio se duerme** tras 15 minutos sin uso y tarda cerca de un minuto en despertar. Antes de una
  presentación, abre la URL un rato antes.
- **Prueba de la configuración:** se probó el jar con `PORT=8092` y `-Xmx358m` (equivale al 70 % de 512 MB).
  shopizer, de 1.210 clases, se analizó con un pico de heap de 346 MB: es el tamaño práctico máximo en el
  plan gratuito.

---

## Respuesta: `ProjectAnalysis`

```
repository     url, totalFiles, countByExtension, byExtension (orden: .java .xml .yml .properties, imágenes, resto)
project        buildTool (maven | gradle | maven+gradle | unknown), pomFiles, multiModule,
               springBoot, message (solo si no es Spring Boot)
architecture   summary, components, endpoints, entities, repositories, relations, parseErrors, warnings
               (null si no es Spring Boot, igual que security)
views
  endpointFlows  por controller → endpoint → árbol de llamadas hasta repositorio/entidad      (sección "Controllers")
  dataLayer      entidades, repositorios y queries, uso de entidades por endpoint,
                 datasources por perfil, scripts SQL / migraciones, drivers JDBC                (sección "BD / DBA")
  dependencies   módulos Maven + reporte de vulnerabilidades (null si no es Maven)             (sección "Dependencias")
security       summary (por severidad y categoría) + findings (con file, line, componentId)    (sección "Seguridad")
quality        summary, hotspots, cycles y findings (QUA-01…QUA-08); null si no es Spring Boot  (sección "Calidad")
score          BrainCell Score 0–100: dimensions (con deductions), topActions; null si no es Spring Boot
warnings       advertencias generales (por ejemplo, proyecto Gradle o configuración ilegible)
```

**Campos clave de `architecture`:**
- **`components[]`:**
  - `kind` (CONTROLLER, SERVICE, REPOSITORY, ENTITY…) y `detectedBy`, que explica por qué se clasificó así.
  - Inyección: `dependsOn` y `usedBy`, cada uno con `via` (CONSTRUCTOR, FIELD, SETTER o LOMBOK_CONSTRUCTOR).
  - `implementsIds`, `implementedByIds` y `externalDependencies` (por ejemplo `JdbcTemplate`).
  - `methods[]`, cada uno con `calls` (a quién llama) y `calledBy` (quién lo llama).
- **`endpoints[]`:** `source` indica de dónde salió el endpoint:
  - ANNOTATION: anotado en el propio controller;
  - INTERFACE: heredado de una interfaz del proyecto;
  - OPENAPI: tomado de la especificación, cuando el controller implementa interfaces generadas.
- **`relations[]`:** aristas para grafos, de tipo INJECTS, CALLS, IMPLEMENTS, MANAGES_ENTITY, ASSOCIATION o EXTENDS.

---

## Flujo del análisis

```
POST /api/git/analyze → GitController
  └─ ProjectAnalysisService.analyzeRepository
       └─ GitService.withClonedRepository   valida URL → clona (depth 1) en %TEMP%/git-clone-* → borra al final
            └─ ProjectAnalysisService.analyze(url, carpeta)     ← se puede probar sin git (fixtures)
                 ├─ FileInventoryService        → repository
                 ├─ ProjectDetectorService      → project
                 ├─ MavenAnalyzerService + VersionResolver ── Maven Central
                 ├─ DependencySecurityService   ── OSV.dev + maven-metadata.xml
                 ├─ JavaSourceIndex / ConfigIndex / OpenApiSpecs   (lectura única)
                 ├─ ArchitectureAnalyzer        → architecture (EndpointExtractor, JpaExtractor)
                 ├─ SecurityAnalyzerService     → security (reglas SecurityRule)
                 └─ AnalysisViewBuilder         → views
```

### Estructura del código

| Paquete | Contenido |
|---|---|
| `controller`, `dto` | `GitController` (`POST /api/git/analyze`), `GitRepoRequest` |
| `service` | Orquestación (`ProjectAnalysisService`), Git, inventario, detector, Maven, seguridad de dependencias |
| `service.source` | `JavaSourceIndex` (AST + resolución de tipos), `ConfigIndex` (config con línea y perfil), `OpenApiSpecs` |
| `service.architecture` | `ArchitectureAnalyzer`, `EndpointExtractor`, `JpaExtractor`, utilidades `Annotations` y `MethodIds` |
| `service.security` | `SecurityRule`, `SecurityContext`, `SecurityAnalyzerService`, `Findings`; reglas en `rules/` |
| `service.view` | `AnalysisViewBuilder` (flujos por endpoint y sección de BD) |
| `client` | `MavenRepositoryClient`, `OsvClient` |
| `model`, `model.architecture`, `model.view`, `model.security` | Records de la respuesta |
| `resources/static` | `index.html` (interfaz simple) |

### Cómo funciona la identificación de componentes y llamadas

**Clasificación.** Se hace con la primera anotación encontrada, en este orden: `@SpringBootApplication`,
`@(Rest)ControllerAdvice`, `@(Rest)Controller`, `@Service`, `@Repository`, `@Entity`, `@Configuration`,
`@Component`, etc. También se clasifica por herencia:
- `extends JpaRepository`, `CrudRepository`, … se marca como REPOSITORY, sin necesidad de `@Repository`;
- `@Configuration` con un bean `SecurityFilterChain` se marca como SECURITY_CONFIGURATION.

**Interfaces.** Las interfaces del proyecto que implementa un componente (o que extiende, en el caso de
repositorios) también pasan a ser componentes. Si una interfaz tiene **una sola** implementación, la inyección
y las llamadas se redirigen a esa implementación, como lo haría Spring. Si tiene varias (por ejemplo, una por
perfil), el nodo se queda en la interfaz y lista las `implementations`.

**Inyección.** Se reconocen:
- los parámetros del constructor (si hay uno solo, o el que tiene `@Autowired`/`@Inject`);
- los campos y setters con `@Autowired`, `@Inject` o `@Resource`;
- **Lombok**: con `@RequiredArgsConstructor`, los campos `final`; con `@AllArgsConstructor`, todos los campos.

**Llamadas** (`calls` / `calledBy`). Se detectan las del tipo `campo.metodo(...)`, `this.metodo(...)`, y las que
se hacen sobre parámetros o variables locales cuyo tipo es un componente.
- El método destino se ubica por nombre y número de argumentos. Si hay varias sobrecargas posibles, la
  llamada queda marcada como `ambiguous`.
- Los métodos de Spring Data que el repositorio no declara (`save`, `findById`…) aparecen como métodos
  `inherited` con id `Repo#save(..)`.
- No se registran las llamadas a getters y setters de entidades, porque a las entidades se llega por los repositorios.
- Las llamadas se guardan en **orden de ejecución**: los argumentos se evalúan antes que la llamada que los contiene.

**Flujos** (`views.endpointFlows`). Se recorre el árbol desde el método del endpoint, hasta 6 niveles, con
detección de ciclos (`cycle`) y marca de corte (`truncated`). Los nodos de repositorio llevan su entidad.

**JPA.**
- **Entidades:** tabla (el valor de `@Table` o, por defecto, el nombre en snake_case), campos heredados de
  `@MappedSuperclass` (con `declaredIn`), columnas (`@Column` / `@JoinColumn`) y asociaciones con `mappedBy`.
- **Repositorios:** la entidad y el tipo de id salen de los genéricos, incluso a través de repositorios base.
  Las queries se clasifican como JPQL, NATIVE, DERIVED o CUSTOM.

**OpenAPI** (proyectos *API-first*). Si un controller implementa interfaces que no están en el repositorio
(generadas en la compilación), sus `operationId` se buscan en las especificaciones `openapi`/`swagger` del
repositorio. Se prefiere la operación cuyo tag coincide con el nombre de la interfaz (tag `owners` → `OwnersApi`).
Si no hay especificación, queda una advertencia en `architecture.warnings`.

---

## Reglas de seguridad estáticas

| Regla | Detecta | Severidad |
|---|---|---|
| SEC-01 | Secretos escritos en la config (`password`, `secret`, `token`, `api-key`…), patrones de valor (AWS `AKIA…`, JWT, llaves privadas, tokens de GitHub/Slack/Stripe/Google) y credenciales dentro de URLs | HIGH; MEDIUM si es el valor por defecto de un `${VAR:default}`; LOW en `src/test` |
| SEC-02 | SQL/JPQL armado con `+`, `String.format`, `.formatted()` o `concat`, siguiendo un nivel de variable local (`sql += x`) | HIGH |
| SEC-03 | CSRF deshabilitado (`csrf().disable()`, `csrf(AbstractHttpConfigurer::disable)`, lambda) | MEDIUM; LOW si la sesión es `STATELESS` |
| SEC-04 | CORS abierto: `@CrossOrigin` **sin origins** (permite todos) o con `"*"`, `allowedOrigins("*")`, propiedades `*allowed-origins` | MEDIUM; HIGH con credenciales |
| SEC-05 | Actuator con `exposure.include=*` o endpoints sensibles (`env`, `heapdump`…), shutdown habilitado, `show-details=always` | HIGH / LOW; INFO si Actuator no es dependencia |
| SEC-06 | Endpoints sin Spring Security, o `anyRequest().permitAll()` / `requestMatchers("/**").permitAll()` | HIGH |
| SEC-07 | Consola H2 habilitada / accesible desde otras máquinas | MEDIUM (LOW en perfiles dev/local/test) / HIGH |
| SEC-08 | `debug=true`, `server.error.include-stacktrace` distinto de `never` | LOW / MEDIUM |

**Cómo agregar una regla:** crear una clase `@Component` que implemente `SecurityRule` en `service/security/rules`
y armar los hallazgos con `Findings`. Si una regla falla, se registra en el log y las demás siguen corriendo.

---

## Reglas de calidad (Code Quality Analyzer)

Alimenta dos dimensiones del BrainCell Score (Plan de Trabajo, Tabla 12): **Arquitectura** (respeto de capas,
ciclos, acoplamiento) y **Calidad del código** (tamaño, complejidad, duplicación). Cada hallazgo trae el valor
medido y el umbral (`evidence`) para que cada punto perdido del Score remita a un hallazgo concreto.

| Regla | Dimensión | Detecta | Severidad |
|---|---|---|---|
| QUA-01 | CODE | Clase con más de 500 líneas de código (sin blancos ni comentarios) | MEDIUM; HIGH > 1000 |
| QUA-02 | CODE | Método con más de 50 líneas de código | LOW; MEDIUM > 100 |
| QUA-03 | CODE | Complejidad ciclomática (McCabe) mayor a 10 | MEDIUM; HIGH > 20 |
| QUA-04 | CODE | Inyección por campo (`@Autowired` en el atributo) | LOW |
| QUA-05 | ARCHITECTURE | Violación de capas: controller → repositorio; servicio/repositorio → controller; repositorio → servicio | MEDIUM / HIGH |
| QUA-06 | ARCHITECTURE | Dependencia circular por inyección (Tarjan); se reporta como camino `A → B → A` | HIGH |
| QUA-07 | ARCHITECTURE | Más de 7 dependencias inyectadas (componentes + beans externos) | MEDIUM; HIGH > 12 |
| QUA-08 | CODE | Duplicación básica: métodos de 8+ líneas con el mismo cuerpo, ignorando formato y comentarios | LOW; MEDIUM con 3+ copias |

- **Complejidad:** 1 + `if`, `for`, `while`, `do`, cada etiqueta `case`, `catch`, `?:`, `&&` y `||`. Las lambdas
  cuentan en su método; las clases anónimas y anidadas se miden aparte.
- **Se excluye** el código anotado con `@Generated`.
- **Respuesta:** `quality.summary` (totales, complejidad media/máxima, conteos por severidad, dimensión y regla),
  `quality.hotspots` (las 10 clases más complejas/extensas), `quality.cycles` y `quality.findings`.
- **Umbrales:** `QualityThresholds.defaults()`; las pruebas usan umbrales propios.
- **Validación real:** `spring-petclinic` (25 clases, 8,9 s) da 5 hallazgos QUA-05: sus controllers inyectan los
  repositorios directamente, que es justo como está construido ese proyecto de ejemplo.

---

## BrainCell Score

Índice de **0 a 100** con las cuatro dimensiones y los pesos de la Tabla 12 del Plan de Trabajo. Está en
`ProjectAnalysis.score` (null si no es Spring Boot) y lo calcula `service/score/ScoreCalculator`.

| Dimensión | Peso | Fuente | Tope por regla |
|---|---|---|---|
| Arquitectura | 30 % | Hallazgos QUA de dimensión ARCHITECTURE (capas, ciclos, acoplamiento) | 30 puntos |
| Calidad del código | 25 % | Hallazgos QUA de dimensión CODE (tamaño, complejidad, duplicación, inyección por campo) | 30 puntos |
| Seguridad del código | 20 % | Hallazgos SEC-01…SEC-08 | 40 puntos |
| Dependencias | 25 % | DEP-01: vulnerabilidades OSV, tope 25 por dependencia. DEP-02: 2 puntos por dependencia desactualizada, tope 20 | — |

- **Cálculo:** cada dimensión parte de 100 y resta por hallazgo según severidad: CRITICAL 20, HIGH 10,
  MEDIUM 5, LOW 2, INFO 0. Una vulnerabilidad sin severidad publicada cuenta como UNKNOWN (5). La dimensión no
  baja de 0. El total es el promedio ponderado, redondeado.
- **Topes:** existen para que un mismo problema repetido no tape a los demás y para que un proyecto grande no
  pierda puntos solo por su tamaño. `capped=true` indica que la regla llegó al tope.
- **Dimensión sin datos:** si no hay `pom.xml` (por ejemplo, Gradle), Dependencias queda con `score=null` y
  su peso se reparte en proporción (40 / 33,3 / 26,7). Las dependencias sin versión verificable no restan.
- **Explicable:** cada `deduction` trae la regla, los hallazgos, los puntos que resta, `globalImpact` (puntos
  del total que se recuperan al corregirla) y hasta 5 referencias (`archivo:línea` o coordenadas Maven).
  `topActions` son las 5 de mayor impacto: qué corregir primero.
- **Nota:** A 90–100 (Excelente), B 75–89 (Bueno), C 60–74 (Aceptable), D 40–59 (Deficiente), E 0–39 (Crítico).
- **Calibración:** los pesos y puntos son iniciales (criterio experto, como dice el Plan) y se ajustan con
  el corpus. Primeras mediciones (02/12): `spring-petclinic` **86 (B)**; `WebGoat`, que es inseguro a
  propósito, **46 (D)**: Seguridad 18 y Calidad 36.

---

## Configuración (`application.properties`)

| Propiedad | Valor por defecto | Para qué |
|---|---|---|
| `server.port` | `${PORT:8080}` | Puerto (Render lo define con `PORT`) |
| `braincell.git.allowed-hosts` | `github.com,gitlab.com,bitbucket.org` | Hosts que se pueden clonar |
| `braincell.git.clone-timeout` / `max-repository-size-mb` | `60s` / `300` | Timeout de conexión al clonar y tamaño máximo del repositorio |
| `braincell.analysis.max-concurrent` / `queue-timeout` | `1` / `60s` | Análisis simultáneos y espera máxima por turno |
| `braincell.maven.repository-url` | `https://repo1.maven.org/maven2` | Repositorio Maven (se puede apuntar a un mirror) |
| `braincell.osv.url` | `https://api.osv.dev` | Base de datos de vulnerabilidades |
| `braincell.http.connect-timeout` / `read-timeout` | `5s` / `15s` | Timeouts de las llamadas externas |

---

## Cómo probar

**Pruebas unitarias:** `./mvnw test` corre 57 pruebas sin red (lo externo se simula con Mockito). JaCoCo
genera el reporte de cobertura en `target/site/jacoco/index.html`. Al 4 de noviembre la cobertura es de
85,9 % de líneas y 70,2 % de ramas.
- **Fixture `src/test/resources/fixtures/shop`:** es una tienda de ejemplo que reúne:
  - un controller con Lombok, `@CrossOrigin` y una ruta definida por constante;
  - un servicio con interfaz y SQL concatenado;
  - repositorios JPA y Crud;
  - entidades con `@MappedSuperclass` y asociaciones;
  - un `SecurityConfig` inseguro;
  - un `application.yml` con secretos y perfil `prod`;
  - una migración de Flyway.

  Es el caso de referencia para la arquitectura, las vistas y **todas** las reglas.
- **Pruebas con código en línea:** cubren los casos borde de cada regla (lo que sí y lo que no debe
  reportarse), la resolución de tipos, el parseo de configuración y los endpoints que salen de interfaces
  o de OpenAPI.

**Prueba de punta a punta:** con la app corriendo, analizar estos repositorios de referencia.

| Repositorio | Qué valida | Resultado esperado (nov-2026) |
|---|---|---|
| `https://github.com/spring-projects/spring-petclinic.git` | Arquitectura clásica, BOM de Spring Boot | 17 endpoints; `GET /owners` → `findPaginatedForOwnersLastName` → `OwnerRepository#findByLastNameStartingWith` [Owner]; SEC-05 y SEC-06 (sin Spring Security) |
| `https://github.com/spring-petclinic/spring-petclinic-rest.git` | API-first (OpenAPI), Spring Security, varias implementaciones por perfil | 37 endpoints (36 desde OpenAPI) con `@PreAuthorize`; 36/37 flujos llegan a una entidad; ~17 SEC-02 reales (`createQuery("..." + id)`) |
| `https://github.com/kozmer/log4j-shell-poc.git` | Vulnerabilidades de dependencias en un proyecto que no es Spring | `springBoot=false` con el mensaje; `log4j-core 2.14.1` con CRITICAL CVE-2021-44228 (Log4Shell) |
| `https://github.com/ZCShou/GoGoGo` | Repositorio que no es Spring Boot | `springBoot=false`, mensaje en la página; sin arquitectura ni seguridad |

**Otras verificaciones:**
- `{"repoUrl":"file:///C:/Windows"}` debe responder 400.
- Al terminar no deben quedar carpetas `git-clone-*` en `%TEMP%`.

> Los números cambian con el tiempo porque los repositorios, OSV.dev y Maven Central se actualizan.

---

## Manera de trabajar

1. **Se parte del cronograma** (Gantt en `../BrainCell Cronogram.jpg`). Antes de cada bloque se revisa qué
   está hecho y qué falta, se propone un plan y se confirma antes de implementar.
2. **Se implementa por fases pequeñas.** Cada fase se cierra con:
   - pruebas del bloque (fixture más casos borde en línea);
   - `./mvnw test` en verde;
   - una prueba de punta a punta con los repositorios de referencia.

   Cuando la prueba real muestra un hueco (por ejemplo, los endpoints de OpenAPI en petclinic-rest), se
   corrige y se agrega su prueba.
3. **Convenciones de código:**
   - Identificadores, comentarios y mensajes técnicos (logs, `warnings`) en **inglés**. La interfaz, los
     títulos y recomendaciones de los hallazgos y la documentación, en **español**.
   - Inyección por constructor.
   - Resultados como **records** en `model.*`, sin `Map<String,Object>` en la respuesta.
   - Integraciones externas en `client/`, configurables con `braincell.*` y con timeouts.
   - Comentarios solo donde el *porqué* no es evidente.
4. **Seguridad por defecto:**
   - No ejecutar nada del repositorio analizado.
   - Enmascarar los secretos.
   - Validar las entradas.
   - Usar parsers seguros (XML sin DOCTYPE, YAML con `SafeConstructor`).
5. **Commits:** se hacen al cerrar cada bloque, cuando se pide explícitamente.
   ⚠️ A la fecha solo existe el commit inicial; el trabajo descrito aquí está pendiente de commit.

---

## Estado frente al cronograma (al 2026-11-04, semana 45)

| Tarea | Plan | Estado |
|---|---|---|
| Planeación, requisitos, arquitectura | 24/08 – 04/09 | ✅ |
| Módulo Git | 07/09 – 11/09 | ✅ |
| Detector de Proyecto | 14/09 – 18/09 | ✅ |
| Maven Analyzer | 21/09 – 25/09 | ✅ |
| Integración JavaParser | 28/09 – 02/10 | ✅ Java 21, lectura única con índice de tipos |
| Java Structure Analyzer | 05/10 – 09/10 | ✅ Tipos, métodos y herencia de componentes. Los campos solo se exponen en las entidades |
| Spring Architecture Analyzer | 12/10 – 16/10 | ✅ Componentes, inyección, grafo de llamadas, endpoints (anotación, interfaz, OpenAPI), JPA |
| Consolidación del Modelo | 19/10 – 23/10 | ✅ `ProjectAnalysis` con records y vistas por sección |
| Code Quality Analyzer | 26/10 – 30/10 | ✅ Entregado el 02/12 con atraso: 8 reglas (QUA-01…08), métricas y hotspots |
| Security Analyzer (estático) | 02/11 – 06/11 | ✅ 8 reglas (6 acordadas y 2 opcionales) |
| Dependency Security Analyzer | 09/11 – 13/11 | ✅ Adelantado |
| BrainCell Score | 16/11 – 18/11 | ✅ Entregado el 02/12 con atraso: 4 dimensiones de la Tabla 12, deducciones explicables |
| Knowledge Generator / Documentación | 19/11 – 01/12 | ❌ |
| Integración, pruebas, sustentación, entrega | 02/12 – 18/12 | ❌ |

> Nota: el archivo `../BrainCell Cronogram.gan` ahora tiene el cronograma de otro proyecto (*Vortex Routine*).
> La referencia válida es la imagen `.jpg`.

## Próximos pasos

1. **Interfaz:** mostrar la información con acordeones por sección:
   - Controllers → endpoint → flujo;
   - BD/DBA;
   - Dependencias;
   - Seguridad.
2. ~~**Code Quality Analyzer**~~ (hecho el 02/12, ver [Reglas de calidad](#reglas-de-calidad-code-quality-analyzer)):
   - tamaño de clases y métodos;
   - complejidad ciclomática;
   - inyección por campo;
   - controllers que acceden directo a repositorios (se puede sacar de `relations`).
3. ~~**BrainCell Score**~~ (hecho el 02/12, ver [BrainCell Score](#braincell-score)): sobre `security`, `views.dependencies` y la calidad.
4. **Knowledge Generator y documentación:** una plantilla Markdown construida desde `ProjectAnalysis`.

## Limitaciones conocidas

- **Llamadas sin resolver:**
  - cadenas como `a.b().c()`;
  - utilidades estáticas;
  - eventos (`@EventListener`);
  - beans creados con `@Bean` sobre clases sin anotación;
  - sobrecargas con el mismo número de argumentos (quedan marcadas como `ambiguous`).
- **Kotlin está fuera del alcance:** solo se leen archivos `.java`. Una app Spring Boot escrita en Kotlin
  (por ejemplo `spring-petclinic-kotlin`) sale con `springBoot=false` y el mensaje de "no es Spring Boot".
- **Endpoints no soportados:** WebFlux funcional (`RouterFunction`). Los mappers XML de MyBatis no se analizan
  (un proyecto con MyBatis, como `spring-boot-realworld-example-app`, sale con 0 entidades).
- **SEC-02:** sigue un solo nivel de variable local; no rastrea `StringBuilder` ni valores que pasan entre métodos.
- **Dependencias:** las transitivas no se analizan, ni los repositorios privados de `<repositories>`. Tampoco
  se resuelve `${revision}` en el parent.
- **Cachés:** las de Maven y OSV viven en memoria y no tienen límite (para producción, usar Caffeine).
- **Tamaño de la respuesta:** puede ser grande (~360 KB para petclinic-rest). Si hace falta, se puede
  paginar o pedir por secciones.
