package com.mandrecode.tempo.contract

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class OpenApiExamplesSelfTest {
    private val validator = OpenApiContractValidator.loadDefault()

    @Test
    fun `every inline example in openapi yaml validates against its declared schema`() {
        val examples = validator.allInlineExamples()
        assertThat(examples).isNotEmpty()

        val failures =
            examples.mapNotNull { example ->
                val schemaName = example.schemaRef.substringAfterLast("/")
                val result = validator.validateSchema(schemaName, example.jsonValue, example.name)
                if (result.isValid) null else result.formatMessage()
            }
        assertThat(failures).isEmpty()
    }
}
