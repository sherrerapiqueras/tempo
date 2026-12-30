package com.mandrecode.tempo.contract

import com.networknt.schema.Schema
import com.networknt.schema.SchemaLocation
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SchemaRegistryConfig
import com.networknt.schema.dialect.Dialects
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.json.JsonMapper
import tools.jackson.dataformat.yaml.YAMLMapper
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Loads `api/openapi.yaml` once into a cached Jackson 3 AST and OpenAPI 3.1 [SchemaRegistry].
 */
internal class OpenApiSpec(
    val specPath: Path,
    val root: JsonNode,
    private val registry: SchemaRegistry,
) {
    private val baseUri: String = OPENAPI_BASE_URI
    private val schemaCache = ConcurrentHashMap<String, Schema>()
    val jsonMapper: ObjectMapper = JsonMapper.builder().build()

    fun componentSchema(schemaName: String): Schema = schemaAtPointer("#/components/schemas/$schemaName")

    fun schemaAtPointer(pointer: String): Schema =
        schemaCache.computeIfAbsent(pointer) {
            val location = SchemaLocation.of("$baseUri$pointer")
            registry.getSchema(location)
        }

    fun resolveNode(pointer: String): JsonNode? {
        val normalized = pointer.removePrefix("#")
        val resolved = root.at(normalized)
        return if (resolved.isMissingNode) null else resolved
    }

    fun dereference(node: JsonNode): JsonNode {
        var current = node
        var hops = 0
        while (current.has(REF_KEY) && hops < MAX_REF_HOPS) {
            val ref = current.get(REF_KEY).asString()
            current = resolveNode(ref)
                ?: error("Unresolved OpenAPI \$ref '$ref' in $specPath")
            hops++
        }
        return current
    }

    companion object {
        const val SPEC_PROPERTY = "tempo.openapi.specPath"
        private const val OPENAPI_BASE_URI = "https://tempo.local/openapi.yaml"
        private const val RELATIVE_SPEC_PATH = "api/openapi.yaml"
        private const val REF_KEY = "\$ref"
        private const val MAX_REF_HOPS = 10
        private const val MAX_PARENT_SEARCH_DEPTH = 6

        private val yamlMapper: ObjectMapper = YAMLMapper.builder().build()

        fun load(explicitPath: Path? = null): OpenApiSpec {
            val path = (explicitPath ?: resolveDefaultPath()).toAbsolutePath().normalize()
            require(Files.isRegularFile(path)) {
                "OpenAPI spec not found at '$path'. Pass -D$SPEC_PROPERTY=/abs/path/to/api/openapi.yaml."
            }
            val root = Files.newBufferedReader(path).use { reader -> yamlMapper.readTree(reader) }
            val jsonMapper = JsonMapper.builder().build()
            val rootJson = jsonMapper.writeValueAsString(root)
            val registryConfig =
                SchemaRegistryConfig
                    .builder()
                    .locale(Locale.ENGLISH)
                    .formatAssertionsEnabled(true)
                    .build()
            val registry =
                SchemaRegistry.withDialect(Dialects.getOpenApi31()) { builder ->
                    builder.schemaRegistryConfig(registryConfig)
                    builder.schemas(mapOf(OPENAPI_BASE_URI to rootJson))
                }
            return OpenApiSpec(specPath = path, root = root, registry = registry)
        }

        private fun resolveDefaultPath(): Path {
            val fromProperty = System.getProperty(SPEC_PROPERTY)?.trim()?.takeIf { it.isNotEmpty() }
            if (fromProperty != null) {
                return Path.of(fromProperty)
            }
            var dir: Path? = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize()
            var depth = 0
            while (dir != null && depth < MAX_PARENT_SEARCH_DEPTH) {
                val candidate = dir.resolve(RELATIVE_SPEC_PATH)
                if (Files.isRegularFile(candidate)) {
                    return candidate
                }
                dir = dir.parent
                depth++
            }
            error("Could not locate '$RELATIVE_SPEC_PATH' from '${System.getProperty("user.dir")}'.")
        }
    }
}
