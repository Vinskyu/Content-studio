package com.contentstudio.app

import com.contentstudio.app.runtime.BridgePayload
import com.contentstudio.app.runtime.RunRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tes JVM nyata untuk kontrak data yang dipakai jalur kirim pesan:
 * parsing event SSE, pesan error, dan status proses per (workspace, project).
 */
class BridgeContractTest {

    @Test
    fun parsesDeltaEvent() {
        val event = BridgePayload.parseDataLine("""{"type":"delta","text":"Halo"}""")
        assertEquals("delta", event?.type)
        assertEquals("Halo", event?.text)
    }

    @Test
    fun parsesStatusAndErrorEvents() {
        val status = BridgePayload.parseDataLine("""{"type":"status","text":"Memuat konteks"}""")
        assertEquals("status", status?.type)

        val error = BridgePayload.parseDataLine("""{"type":"error","text":"CLI belum siap"}""")
        assertEquals("error", error?.type)
        assertEquals("CLI belum siap", error?.text)
    }

    @Test
    fun ignoresKeepAliveAndBrokenJson() {
        assertNull(BridgePayload.parseDataLine(""))
        assertNull(BridgePayload.parseDataLine(": keep-alive"))
        assertNull(BridgePayload.parseDataLine("{bukan json"))
    }

    @Test
    fun errorMessageReadsJsonThenFallsBack() {
        assertEquals("Kuota habis", BridgePayload.errorMessage("""{"error":"Kuota habis"}""", 429))
        assertEquals("Gagal", BridgePayload.errorMessage("""{"message":"Gagal"}""", 500))
        assertEquals("HTTP 503", BridgePayload.errorMessage("", 503))
        assertEquals("bad gateway", BridgePayload.errorMessage("  bad gateway  ", 502))
    }

    @Test
    fun runStatusIsScopedPerWorkspaceAndProject() {
        val payload = """
            {"status":"ok","running":true,"state":"running","runs":[
              {"workspace":"A","project":"P1","label":"P1","active":true,"started_at":123},
              {"workspace":"B","project":"P2","label":"P2","active":true,"started_at":456}
            ]}
        """.trimIndent()

        val mine = RunRegistry.parseRunStatus(payload, "A", "P1")
        assertTrue(mine.running)
        assertEquals("running", mine.state)
        assertEquals(123L, mine.startedAt)

        // Project lain yang berjalan TIDAK boleh dianggap milik layar ini.
        val other = RunRegistry.parseRunStatus(payload, "A", "P2")
        assertFalse(other.running)
        assertEquals("stopped", other.state)
    }

    @Test
    fun stoppedStatusWithoutCrash() {
        val stopped = RunRegistry.parseRunStatus(
            """{"status":"ok","running":false,"state":"stopped","runs":[]}""",
            "A", "P1"
        )
        assertFalse(stopped.running)
        assertEquals("stopped", stopped.state)

        val empty = RunRegistry.parseRunStatus("", "A", "P1")
        assertFalse(empty.running)
        assertEquals("stopped", empty.state)

        val broken = RunRegistry.parseRunStatus("{rusak", "A", "P1")
        assertFalse(broken.running)
        assertEquals("stopped", broken.state)
        assertEquals("stopped", broken.state)
    }

    @Test
    fun keysAreDistinctPerProject() {
        val p1 = RunRegistry.keyOf("A", "P1")
        val p2 = RunRegistry.keyOf("A", "P2")
        assertTrue(p1 != p2)
        assertEquals(p1, RunRegistry.keyOf(" A ", " P1 "))
    }
}
