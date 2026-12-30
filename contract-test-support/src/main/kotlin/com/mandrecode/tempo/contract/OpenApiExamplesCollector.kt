package com.mandrecode.tempo.contract

import tools.jackson.databind.JsonNode

private val HTTP_METHODS = setOf("get", "post", "put", "patch", "delete", "head", "options")

internal fun collectPathExamples(
    spec: OpenApiSpec,
    out: MutableList<SpecExample>,
) {
    val paths = spec.root.get("paths") ?: return
    paths.propertyNames().forEach { path ->
        val pathNode = paths.get(path)
        pathNode
            .propertyNames()
            .filter { it.lowercase() in HTTP_METHODS }
            .forEach { method ->
                val op = pathNode.get(method)
                val requestContent = op.get("requestBody")?.let(spec::dereference)?.get("content")
                extractMediaExamples(spec, "${method.uppercase()} $path [request]", requestContent, out)
                val responses = op.get("responses")
                responses?.propertyNames()?.forEach { status ->
                    val respContent = spec.dereference(responses.get(status)).get("content")
                    extractMediaExamples(spec, "${method.uppercase()} $path [$status]", respContent, out)
                }
            }
    }
}

internal fun collectComponentResponseExamples(
    spec: OpenApiSpec,
    out: MutableList<SpecExample>,
) {
    val responses = spec.root.get("components")?.get("responses") ?: return
    responses.propertyNames().forEach { name ->
        extractMediaExamples(spec, "components.responses.$name", responses.get(name).get("content"), out)
    }
}

private fun extractMediaExamples(
    spec: OpenApiSpec,
    label: String,
    mediaParent: JsonNode?,
    out: MutableList<SpecExample>,
) {
    if (mediaParent == null) return
    mediaParent.propertyNames().forEach { mediaType ->
        val mediaNode = mediaParent.get(mediaType)
        val schemaRef = mediaNode.get("schema")?.get(REF_KEY)?.asString() ?: return@forEach
        mediaNode.get("example")?.let { ex ->
            out += SpecExample("$label ($mediaType)", schemaRef, spec.jsonMapper.writeValueAsString(ex))
        }
        val examplesNode = mediaNode.get("examples")
        examplesNode?.propertyNames()?.forEach { exName ->
            examplesNode.get(exName).get("value")?.let { ex ->
                out +=
                    SpecExample(
                        "$label ($mediaType, example=$exName)",
                        schemaRef,
                        spec.jsonMapper.writeValueAsString(ex),
                    )
            }
        }
    }
}

private const val REF_KEY = "\$ref"
