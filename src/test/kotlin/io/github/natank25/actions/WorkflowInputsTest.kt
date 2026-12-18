package io.github.natank25.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkflowInputsTest {
    private val workflow = """
        name: Deploy
        on:
          push:
            branches: [main]
          workflow_dispatch:
            inputs:
              environment:
                description: Where to deploy
                type: choice
                required: true
                options: [staging, production]
                default: staging
              dry_run:
                type: boolean
                default: true
              replicas:
                type: number
              note:
                description: ''
        jobs:
          deploy:
            runs-on: ubuntu-latest
            steps: [{ run: echo hi }]
    """.trimIndent()

    @Test
    fun `inputs of a workflow_dispatch trigger`() {
        val inputs = WorkflowInputs.parse(workflow)!!
        assertEquals(listOf("environment", "dry_run", "replicas", "note"), inputs.map { it.name })
        val env = inputs[0]
        assertEquals(WorkflowInput.Type.CHOICE, env.type)
        assertEquals(listOf("staging", "production"), env.options)
        assertEquals("staging", env.default)
        assertEquals(true, env.required)
        assertEquals("Where to deploy", env.description)
        assertEquals(WorkflowInput.Type.BOOLEAN, inputs[1].type)
        assertEquals("true", inputs[1].default)
        assertEquals(WorkflowInput.Type.NUMBER, inputs[2].type)
        assertEquals(WorkflowInput.Type.STRING, inputs[3].type)
        assertNull(inputs[3].description)
    }

    @Test
    fun `a trigger without inputs, and workflows that can't be run by hand`() {
        assertEquals(emptyList<WorkflowInput>(), WorkflowInputs.parse("on: workflow_dispatch\njobs: {}"))
        assertEquals(emptyList<WorkflowInput>(), WorkflowInputs.parse("on: [push, workflow_dispatch]"))
        assertEquals(emptyList<WorkflowInput>(), WorkflowInputs.parse("on:\n  workflow_dispatch:\n"))
        assertNull(WorkflowInputs.parse("on: [push]"))
        assertNull(WorkflowInputs.parse("on:\n  push: {}"))
        assertNull(WorkflowInputs.parse("not: [valid"))
        assertNull(WorkflowInputs.parse("- a list"))
    }

    @Test
    fun `required and number checks, and only filled values are sent`() {
        val inputs = WorkflowInputs.parse(workflow)!!
        val values = mapOf("environment" to "", "dry_run" to "false", "replicas" to "two", "note" to "  ")
        assertEquals(listOf("environment", "replicas"), WorkflowInputs.invalid(inputs, values))
        assertEquals(emptyList<String>(), WorkflowInputs.invalid(inputs, values + mapOf("environment" to "production", "replicas" to "3")))
        assertEquals(mapOf("environment" to "production", "dry_run" to "false", "replicas" to "3"),
            WorkflowInputs.toSend(inputs, values + mapOf("environment" to "production", "replicas" to " 3 ")))
    }
}
