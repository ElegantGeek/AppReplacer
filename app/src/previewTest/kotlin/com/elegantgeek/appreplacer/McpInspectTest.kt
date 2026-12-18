package com.elegantgeek.appreplacer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class McpInspectTest {

    @Test fun nullBodyBecomesInternalErrorEnvelopeSource() {
        val out = McpServer.inspectNativeBody(null)
        assertTrue(out is McpServer.McpInspection.Err)
        val err = out as McpServer.McpInspection.Err
        assertEquals(-32603L, err.code)
        assertTrue(err.message.isNotBlank())
    }

    @Test fun blankBodyBecomesInternalError() {
        val out = McpServer.inspectNativeBody("  ")
        assertTrue(out is McpServer.McpInspection.Err)
        assertEquals(-32603L, (out as McpServer.McpInspection.Err).code)
    }

    @Test fun nonJsonBodyBecomesInternalError() {
        val out = McpServer.inspectNativeBody("not-a-json")
        assertTrue(out is McpServer.McpInspection.Err)
        assertEquals(-32603L, (out as McpServer.McpInspection.Err).code)
    }

    @Test fun errorObjectKeepsNativeCodeAndMessage() {
        val body = """{"jsonrpc":"2.0","id":7,"error":{"code":-32601,"message":"method not found"}}"""
        val out = McpServer.inspectNativeBody(body)
        val err = out as McpServer.McpInspection.Err
        assertEquals(-32601L, err.code)
        assertEquals("method not found", err.message)
    }

    @Test fun isErrorFlagIsTreatedAsError() {
        val body = """{"jsonrpc":"2.0","id":9,"isError":true,"message":"tools table empty"}"""
        val out = McpServer.inspectNativeBody(body)
        val err = out as McpServer.McpInspection.Err
        assertTrue(err.code != 0L)
        assertEquals("tools table empty", err.message)
    }

    @Test fun errorMissingCodeFallsBackToServerError() {
        val body = """{"jsonrpc":"2.0","id":3,"error":{"message":"boom"}}"""
        val err = McpServer.inspectNativeBody(body) as McpServer.McpInspection.Err
        assertEquals(-32000L, err.code)
    }

    @Test fun normalBodyPassesThroughOk() {
        val body = """{"jsonrpc":"2.0","id":1,"result":{"tools":[]}}"""
        val out = McpServer.inspectNativeBody(body)
        assertTrue(out is McpServer.McpInspection.Ok)
        assertEquals(body, (out as McpServer.McpInspection.Ok).body)
    }

    @Test fun errorEnvelopeEchoesIdAndFields() {
        val envelope = JSONObject(McpServer.errorEnvelope(7, -32601L, "method not found"))
        assertEquals("2.0", envelope.getString("jsonrpc"))
        assertEquals(7, envelope.getInt("id"))
        val err = envelope.getJSONObject("error")
        assertEquals(-32601L, err.getLong("code"))
        assertEquals("method not found", err.getString("message"))
    }

    @Test fun errorEnvelopeNullIdBecomesJsonNull() {
        val envelope = JSONObject(McpServer.errorEnvelope(null, -32603L, "internal"))
        assertTrue(envelope.isNull("id"))
    }

    @Test fun authAcceptsExactBearerTokenOnly() {
        assertTrue(McpServer.isAuthorizedHeader("Bearer abc123", "abc123"))
        assertTrue(McpServer.isAuthorizedHeader("bearer  abc123 ", "abc123"))
        assertTrue(!McpServer.isAuthorizedHeader("Bearer abc124", "abc123"))
        assertTrue(!McpServer.isAuthorizedHeader("abc123", "abc123"))
        assertTrue(!McpServer.isAuthorizedHeader(null, "abc123"))
        assertTrue(!McpServer.isAuthorizedHeader("Bearer ", "abc123"))
        assertTrue(!McpServer.isAuthorizedHeader("Bearer abc", ""))
    }

    @Test fun tokenIs32HexAndRotatesPerCall() {
        val a = McpServer.newToken()
        val b = McpServer.newToken()
        assertEquals(32, a.length)
        assertTrue(a.all { it in "0123456789abcdef" })
        assertTrue(a != b)
    }
}
