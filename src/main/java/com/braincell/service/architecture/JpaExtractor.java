package com.braincell.service.architecture;

import com.braincell.model.architecture.*;
import com.braincell.service.source.JavaSourceIndex;
import com.braincell.service.source.JavaSourceIndex.SourceType;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Reads JPA entities and Spring Data repositories.
 */
final class JpaExtractor {

    private static final int MAX_HIERARCHY_DEPTH = 5;

    static final Set<String> SPRING_DATA_REPOSITORIES = Set.of(
            "Repository", "CrudRepository", "ListCrudRepository", "PagingAndSortingRepository",
            "ListPagingAndSortingRepository", "JpaRepository", "MongoRepository", "ReactiveCrudRepository",
            "ReactiveSortingRepository", "R2dbcRepository", "ElasticsearchRepository", "RevisionRepository");

    private static final Map<String, String> ASSOCIATIONS = Map.of(
            "OneToOne", "ONE_TO_ONE",
            "OneToMany", "ONE_TO_MANY",
            "ManyToOne", "MANY_TO_ONE",
            "ManyToMany", "MANY_TO_MANY");

    private static final Pattern DERIVED_QUERY = Pattern.compile(
            "^(find|read|get|query|search|stream|count|exists|delete|remove)[A-Z0-9]?.*");

    /**
     * @param entityType and idType as written in the generics of the Spring Data interface
     */
    record SpringDataBase(String baseInterface, String entityType, String idType) {}

    private JpaExtractor() {
    }

    static Optional<SpringDataBase> springDataBase(SourceType type, JavaSourceIndex index) {
        return springDataBase(type, index, 0);
    }

    private static Optional<SpringDataBase> springDataBase(SourceType type, JavaSourceIndex index, int depth) {
        if (!(type.declaration() instanceof ClassOrInterfaceDeclaration declaration)
                || !declaration.isInterface() || depth > MAX_HIERARCHY_DEPTH) {
            return Optional.empty();
        }
        for (ClassOrInterfaceType extended : declaration.getExtendedTypes()) {
            List<String> args = extended.getTypeArguments()
                    .map(list -> list.stream().map(Type::asString).toList())
                    .orElse(List.of());
            if (SPRING_DATA_REPOSITORIES.contains(extended.getNameAsString())) {
                return Optional.of(new SpringDataBase(extended.getNameAsString(), arg(args, 0), arg(args, 1)));
            }
            Optional<SourceType> parent = index.resolve(extended.getNameWithScope(), type);
            if (parent.isPresent()) {
                Optional<SpringDataBase> base = springDataBase(parent.get(), index, depth + 1);
                if (base.isPresent()) {
                    // a generic base repository gets its concrete types from this declaration
                    return Optional.of(args.size() >= 2
                            ? new SpringDataBase(base.get().baseInterface(), args.get(0), args.get(1))
                            : base.get());
                }
            }
        }
        return Optional.empty();
    }

    static EntityInfo entity(SourceType type, ComponentKind kind, JavaSourceIndex index) {
        String table = kind == ComponentKind.ENTITY
                ? Annotations.find(type.declaration(), "Table")
                    .flatMap(t -> Annotations.stringAttribute(t, "name"))
                    .filter(name -> !name.isEmpty())
                    .orElse(snakeCase(type.simpleName()))
                : null;

        String superclassId = superclass(type, index).map(SourceType::fqn).orElse(null);

        List<EntityField> fields = new ArrayList<>();
        List<EntityAssociation> associations = new ArrayList<>();
        collectFields(type, index, fields, associations, 0);

        EntityField idField = fields.stream().filter(EntityField::id).findFirst().orElse(null);
        return new EntityInfo(type.fqn(), type.simpleName(), kind, table, superclassId,
                idField == null ? null : idField.name(), idField == null ? null : idField.type(),
                fields, associations);
    }

    static JpaRepositoryInfo repository(SourceType type, SpringDataBase base, JavaSourceIndex index) {
        String entityId = base.entityType() == null ? null
                : index.resolve(base.entityType(), type).map(SourceType::fqn).orElse(null);

        List<RepositoryQuery> queries = new ArrayList<>();
        for (MethodDeclaration method : type.declaration().getMethods()) {
            String methodId = MethodIds.of(type.fqn(), method);
            boolean modifying = Annotations.has(method, "Modifying");
            Optional<AnnotationExpr> query = Annotations.find(method, "Query");
            if (query.isPresent()) {
                String text = Annotations.attribute(query.get(), "value")
                        .map(e -> String.join(" ", Annotations.strings(e, type.declaration())))
                        .orElse(null);
                String kind = Annotations.booleanAttribute(query.get(), "nativeQuery") ? "NATIVE" : "JPQL";
                queries.add(new RepositoryQuery(methodId, method.getNameAsString(), kind, text, modifying));
            } else {
                String kind = method.getBody().isEmpty() && DERIVED_QUERY.matcher(method.getNameAsString()).matches()
                        ? "DERIVED" : "CUSTOM";
                queries.add(new RepositoryQuery(methodId, method.getNameAsString(), kind, null, modifying));
            }
        }
        return new JpaRepositoryInfo(type.fqn(), entityId, base.entityType(), base.idType(),
                base.baseInterface(), queries);
    }

    static String snakeCase(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    static Optional<SourceType> superclass(SourceType type, JavaSourceIndex index) {
        if (type.declaration() instanceof ClassOrInterfaceDeclaration declaration
                && !declaration.isInterface() && !declaration.getExtendedTypes().isEmpty()) {
            return index.resolve(declaration.getExtendedTypes().get(0).getNameWithScope(), type);
        }
        return Optional.empty();
    }

    private static void collectFields(SourceType type, JavaSourceIndex index, List<EntityField> fields,
                                      List<EntityAssociation> associations, int depth) {
        if (depth > MAX_HIERARCHY_DEPTH) {
            return;
        }
        // inherited fields first, as in the table
        superclass(type, index)
                .filter(parent -> Annotations.has(parent.declaration(), "MappedSuperclass")
                        || Annotations.has(parent.declaration(), "Entity"))
                .ifPresent(parent -> collectFields(parent, index, fields, associations, depth + 1));

        for (FieldDeclaration field : type.declaration().getFields()) {
            if (field.isStatic() || field.hasModifier(Modifier.Keyword.TRANSIENT) || Annotations.has(field, "Transient")) {
                continue;
            }
            Optional<AnnotationExpr> association = Annotations.find(field, ASSOCIATIONS.keySet());
            for (VariableDeclarator variable : field.getVariables()) {
                String name = variable.getNameAsString();
                String fieldType = variable.getType().asString();
                boolean id = Annotations.has(field, "Id") || Annotations.has(field, "EmbeddedId");

                if (association.isPresent()) {
                    String associationType = ASSOCIATIONS.get(Annotations.simpleName(association.get()));
                    String targetType = elementType(variable.getType());
                    String targetId = index.resolve(targetType, type).map(SourceType::fqn).orElse(null);
                    String mappedBy = Annotations.stringAttribute(association.get(), "mappedBy").orElse(null);
                    associations.add(new EntityAssociation(name, associationType, targetType, targetId,
                            mappedBy, mappedBy == null));

                    boolean singleValued = associationType.equals("MANY_TO_ONE") || associationType.equals("ONE_TO_ONE");
                    String column = Annotations.find(field, "JoinColumn")
                            .flatMap(j -> Annotations.stringAttribute(j, "name"))
                            .orElse(singleValued && mappedBy == null ? snakeCase(name) + "_id" : null);
                    fields.add(new EntityField(name, fieldType, column, id, null, type.fqn()));
                } else {
                    Optional<AnnotationExpr> column = Annotations.find(field, "Column");
                    String columnName = column.flatMap(c -> Annotations.stringAttribute(c, "name"))
                            .filter(n -> !n.isEmpty())
                            .orElse(snakeCase(name));
                    Boolean nullable = column.flatMap(c -> Annotations.attribute(c, "nullable"))
                            .map(e -> Boolean.valueOf(e.toString()))
                            .orElse(null);
                    fields.add(new EntityField(name, fieldType, columnName, id, nullable, type.fqn()));
                }
            }
        }
    }

    // List<Order> -> Order, Map<String, Order> -> Order, Order -> Order
    private static String elementType(Type type) {
        if (type instanceof ClassOrInterfaceType classType && classType.getTypeArguments().isPresent()
                && !classType.getTypeArguments().get().isEmpty()) {
            List<Type> arguments = classType.getTypeArguments().get();
            return arguments.get(arguments.size() - 1).asString();
        }
        return type.asString();
    }

    private static String arg(List<String> args, int index) {
        return index < args.size() ? args.get(index) : null;
    }
}
