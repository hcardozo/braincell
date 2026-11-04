package com.braincell.service.source;

import com.braincell.service.source.JavaSourceIndex.SourceType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JavaSourceIndexTest {

    private final JavaSourceIndex index = JavaSourceIndex.fromSources(Map.of(
            "a/Service.java", """
                    package com.a;
                    import com.b.Repo;
                    import com.c.*;
                    import org.springframework.data.jpa.repository.JpaRepository;
                    public class Service {
                        static class Helper {}
                        record Dto(String name) {}
                    }
                    """,
            "a/Sibling.java", "package com.a; public class Sibling {}",
            "b/Repo.java", "package com.b; public interface Repo {}",
            "c/Util.java", "package com.c; public class Util {}",
            "d/Unique.java", "package com.d; public class Unique {}",
            "broken/Broken.java", "package broken; public class Broken {"));

    @Test
    void resolvesNamesAsTheCompilerWould() {
        SourceType service = index.type("com.a.Service").orElseThrow();
        assertThat(resolve("Repo", service)).isEqualTo("com.b.Repo");
        assertThat(resolve("Sibling", service)).isEqualTo("com.a.Sibling");
        assertThat(resolve("Util", service)).isEqualTo("com.c.Util");
        assertThat(resolve("Helper", service)).isEqualTo("com.a.Service.Helper");
        assertThat(resolve("List<Repo>", service)).isNull();
        assertThat(resolve("Unique", service)).isEqualTo("com.d.Unique");
        assertThat(resolve("JpaRepository", service)).isNull();
    }

    @Test
    void indexesJava21SyntaxAndReportsParseErrors() {
        assertThat(index.type("com.a.Service.Dto")).isPresent();
        assertThat(index.errors()).singleElement().satisfies(e -> assertThat(e.file()).isEqualTo("broken/Broken.java"));
    }

    private String resolve(String name, SourceType context) {
        return index.resolve(name, context).map(SourceType::fqn).orElse(null);
    }
}
