package com.hiddenobject.game.ws.protocol;

import com.github.victools.jsonschema.generator.Option;
import com.github.victools.jsonschema.generator.OptionPreset;
import com.github.victools.jsonschema.generator.SchemaGenerator;
import com.github.victools.jsonschema.generator.SchemaGeneratorConfigBuilder;
import com.github.victools.jsonschema.generator.SchemaVersion;
import com.github.victools.jsonschema.module.jackson.JacksonOption;
import com.github.victools.jsonschema.module.jackson.JacksonSchemaModule;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

/** Generates the JSON Schema of each protocol root. Lives in test sources, so it never ships. */
final class ProtocolSchemas {
    static final List<Class<?>> ROOTS = List.of(ServerMessage.class, ClientMessage.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SchemaGenerator GENERATOR = createGenerator();

    private ProtocolSchemas() {}

    static String generate(Class<?> root) {
        ObjectNode schema = GENERATOR.generateSchema(root);
        schema.put("title", root.getSimpleName()); // json2ts names the root TypeScript type after the title
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(schema)
                .replace("\r\n", "\n") + "\n"; // Jackson indents with the platform's line ending
    }

    private static SchemaGenerator createGenerator() {
        var config = new SchemaGeneratorConfigBuilder(SchemaVersion.DRAFT_7, OptionPreset.PLAIN_JSON)
                .with(new JacksonSchemaModule(                       // reads @JsonTypeInfo and @JsonSubTypes…
                        JacksonOption.FLATTENED_ENUMS_FROM_JSONPROPERTY)) // …and writes enums as their @JsonProperty names
                .with(Option.DEFINITIONS_FOR_ALL_OBJECTS)      // every record becomes a named definition, so a named TS type
                .with(Option.MAP_VALUES_AS_ADDITIONAL_PROPERTIES) // Map<String, Integer> becomes Record<string, number>, not {}
                .without(Option.EXTRA_OPEN_API_FORMAT_VALUES); // no "int32"/"int64" formats a validator won't know
        config.forFields()
                // Jackson writes every record component, nulls included, so every property is required…
                .withRequiredCheck(field -> true)
                // …and only @Nullable ones may be null. JSpecify's @Nullable sits on the field's TYPE,
                // so read it from getAnnotatedType(), not from the field itself.
                .withNullableCheck(field -> field.getRawMember().getAnnotatedType().isAnnotationPresent(Nullable.class));
        return new SchemaGenerator(config.build());
    }
}