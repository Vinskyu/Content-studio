package com.contentstudio.app

import com.contentstudio.app.runtime.HomeSendPlan
import com.contentstudio.app.runtime.ProjectDraftSession
import com.contentstudio.app.runtime.StudioFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tes kontrak alur Tahap B: cabang Layar 1 dan Mode Draf Layar 4. */
class StageBFlowTest {

    @Test
    fun layar1TanpaWorkspaceMasukRiset() {
        val plan = StudioFlow.planHomeSend(null, "  ide riset tentang kopi  ")
        assertTrue(plan is HomeSendPlan.Research)
        plan as HomeSendPlan.Research
        assertEquals("ide riset tentang kopi", plan.text)
    }

    @Test
    fun layar1DenganWorkspaceMasukProduksi() {
        val plan = StudioFlow.planHomeSend("Kanal Kopi", "video tentang biji kopi")
        assertTrue(plan is HomeSendPlan.Production)
        plan as HomeSendPlan.Production
        assertEquals("Kanal Kopi", plan.workspace)
        assertEquals("video tentang biji kopi", plan.text)
    }

    @Test
    fun layar1WorkspaceKosongDianggapTanpaWorkspace() {
        val plan = StudioFlow.planHomeSend("   ", "diskusi ide")
        assertTrue(plan is HomeSendPlan.Research)
    }

    @Test
    fun layar1PesanKosongTidakMengirim() {
        assertNull(StudioFlow.planHomeSend("Kanal", "   "))
        assertNull(StudioFlow.planHomeSend(null, ""))
    }

    @Test
    fun placeholderMengikutiTarget() {
        assertEquals(
            "Tulis ide riset atau konsep Workspace baru...",
            StudioFlow.homePlaceholder(null)
        )
        assertEquals(
            "Buat proyek baru di Kanal Kopi...",
            StudioFlow.homePlaceholder("Kanal Kopi")
        )
    }

    @Test
    fun drafBatalTidakMeninggalkanFolder() {
        val session = ProjectDraftSession("Kanal")
        session.cancel()
        assertNull(session.committedProject)
        assertTrue("Mode Draf tidak boleh menulis apa pun", session.writes.isEmpty())
    }

    @Test
    fun drafPesanPertamaMembuatProjectDariTopik() {
        val session = ProjectDraftSession("Kanal")
        val name = session.commit("Resep kopi susu gula aren")
        assertNotNull(name)
        assertFalse(StudioFlow.isForbiddenProjectName(name!!))
        assertEquals(name, session.committedProject)
        assertEquals(1, session.writes.size)
    }

    @Test
    fun drafPesanKosongTidakMembuatProject() {
        val session = ProjectDraftSession("Kanal")
        assertNull(session.commit("   "))
        assertTrue(session.writes.isEmpty())
    }

    @Test
    fun namaDrafSelaluAntiEps() {
        listOf(
            "Buat eps 12 tentang kopi",
            "Episode 3: sejarah teh",
            "EP.7 review peralatan"
        ).forEach { prompt ->
            val name = StudioFlow.draftProjectName(prompt)
            assertFalse(name, StudioFlow.isForbiddenProjectName(name))
            assertFalse(name, name.lowercase().contains("eps"))
            assertFalse(name, name.lowercase().contains("episode"))
        }
    }

    @Test
    fun namaDrafKosongJadiProyekBaru() {
        assertEquals("Proyek Baru", StudioFlow.draftProjectName("   "))
        assertEquals("Proyek Baru", StudioFlow.draftProjectName("https://contoh.test/video"))
    }
}
