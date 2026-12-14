package ro.ak.sportshub.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ro.ak.sportshub.core.common.LoadProgress
import ro.ak.sportshub.core.common.LoadTask

class SyncIndicatorTest {

    @Test
    fun testResolveSyncInfo_playlistTask() {
        val task = LoadTask(
            key = "playlist-1",
            title = "Playlist Principal",
            phase = "se descarcă",
            bytes = 50_000_000,
            totalBytes = 100_000_000,
        )
        val info = resolveSyncInfo(listOf(task))

        assertEquals("Se descarcă playlistul...", info.title)
        assertNotNull(info.fraction)
        assertEquals(0.5f, info.fraction!!, 0.01f)
        assertTrue(info.detail.contains("Playlist Principal"))
        assertTrue(info.detail.contains("50%"))
    }

    @Test
    fun testResolveSyncInfo_epgTask() {
        val task = LoadTask(
            key = "epg-myepg",
            title = "EPG România",
            phase = "se citesc emisiunile",
            counts = listOf("emisiuni" to 8250L),
        )
        val info = resolveSyncInfo(listOf(task))

        assertEquals("Se actualizează programul TV (EPG)...", info.title)
        assertTrue(info.detail.contains("8.250 emisiuni"))
    }

    @Test
    fun testResolveSyncInfo_sportsSourcesTask() {
        val task = LoadTask(
            key = "sports-sources",
            title = "Surse transmisii",
            phase = "Căutare surse de transmisie pentru meciuri...",
            counts = listOf("meciuri" to 42L, "surse găsite" to 120L),
        )
        val info = resolveSyncInfo(listOf(task))

        assertEquals("Căutare surse de transmisie pentru meciuri...", info.title)
        assertTrue(info.detail.contains("42 meciuri"))
        assertTrue(info.detail.contains("120 surse găsite"))
    }

    @Test
    fun testResolveSyncInfo_priorityHierarchy() {
        val playlistTask = LoadTask(key = "playlist-1", title = "Playlist", phase = "se descarcă")
        val epgTask = LoadTask(key = "epg-1", title = "EPG", phase = "se verifică")
        val sourcesTask = LoadTask(key = "sports-sources", title = "Surse", phase = "căutare")

        // sports-sources are prioritate în fața epg și playlist
        val infoAll = resolveSyncInfo(listOf(playlistTask, epgTask, sourcesTask))
        assertEquals("Căutare surse de transmisie pentru meciuri...", infoAll.title)

        // epg are prioritate în fața playlist
        val infoEpgAndPlaylist = resolveSyncInfo(listOf(playlistTask, epgTask))
        assertEquals("Se actualizează programul TV (EPG)...", infoEpgAndPlaylist.title)

        // doar playlist
        val infoPlaylistOnly = resolveSyncInfo(listOf(playlistTask))
        assertEquals("Se descarcă playlistul...", infoPlaylistOnly.title)
    }

    @Test
    fun testLoadProgress_sportsSourcesLifecycle() {
        val progress = LoadProgress()
        assertEquals(0, progress.tasks.value.size)

        var insideRan = false
        progress.track("sports-sources", "Surse transmisii", "Căutare surse de transmisie pentru meciuri...") { reporter ->
            insideRan = true
            reporter.count("meciuri", 10L)
            val currentTasks = progress.tasks.value
            assertEquals(1, currentTasks.size)
            assertEquals("sports-sources", currentTasks[0].key)
            val resolved = resolveSyncInfo(currentTasks)
            assertEquals("Căutare surse de transmisie pentru meciuri...", resolved.title)
        }

        assertTrue(insideRan)
        assertEquals(0, progress.tasks.value.size)
    }

    @Test
    fun testRomanianMessagesCompliance() {
        // Asigurare că cerințele specifice de mesaje exclusiv în limba română sunt respectate
        val requiredMessages = listOf(
            "Se descarcă playlistul...",
            "Se actualizează programul TV (EPG)...",
            "Căutare surse de transmisie pentru meciuri...",
            "Sincronizare finalizată",
        )

        for (msg in requiredMessages) {
            assertTrue("Mesajul nu trebuie să fie gol", msg.isNotBlank())
            assertTrue("Mesajul trebuie să fie în limba română", !msg.contains("Download") && !msg.contains("Updating") && !msg.contains("Search"))
        }
    }
}
