package ro.ak.sportshub.data

import android.content.Context
import androidx.room.Room
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ro.ak.sportshub.capturi.CapturiApp
import ro.ak.sportshub.core.database.AkDatabase
import ro.ak.sportshub.core.database.EpgChannelEntity
import ro.ak.sportshub.core.database.EpgDatabase
import ro.ak.sportshub.core.database.EpgMapEntity
import ro.ak.sportshub.core.database.ProgrammeEntity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = CapturiApp::class)
class StorageManagerTest {

    private lateinit var context: Context
    private lateinit var appDb: AkDatabase
    private lateinit var epgDb: EpgDatabase
    private val playingState = MutableStateFlow(false)
    private lateinit var manager: StorageManager

    private val epgDir get() = File(context.noBackupFilesDir, "epg")
    private val logosDir get() = File(context.noBackupFilesDir, "sigle")
    private val sportsDir get() = File(context.noBackupFilesDir, "sports")
    private val timeshiftDir get() = File(context.cacheDir, "timeshift")
    private val updatesDir get() = File(context.cacheDir, "updates")
    private val importDir get() = File(context.cacheDir, "import")

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        appDb = Room.inMemoryDatabaseBuilder(context, AkDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        epgDb = Room.inMemoryDatabaseBuilder(context, EpgDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        manager = StorageManager(context, epgDb, appDb, playingState)
        clearTestDirs()
    }

    @After
    fun tearDown() {
        clearTestDirs()
        appDb.close()
        epgDb.close()
    }

    private fun clearTestDirs() {
        listOf(epgDir, logosDir, sportsDir, timeshiftDir, updatesDir, importDir).forEach {
            if (it.exists()) it.deleteRecursively()
        }
    }

    @Test
    fun auditCalculatesSizesCorrectly() = runBlocking {
        epgDir.mkdirs()
        File(epgDir, "source1.xml.gz").writeBytes(ByteArray(1000))

        logosDir.mkdirs()
        File(logosDir, "logo1.img").writeBytes(ByteArray(2000))

        sportsDir.mkdirs()
        File(sportsDir, "espn-today.json").writeBytes(ByteArray(3000))

        timeshiftDir.mkdirs()
        val session = File(timeshiftDir, "s1").apply { mkdirs() }
        File(session, "b0.ts").writeBytes(ByteArray(4000))

        updatesDir.mkdirs()
        File(updatesDir, "update.apk").writeBytes(ByteArray(5000))

        importDir.mkdirs()
        File(importDir, "import.m3u").writeBytes(ByteArray(6000))

        val breakdown = manager.audit()

        assertEquals(1000L, breakdown.epgFilesBytes)
        assertEquals(2000L, breakdown.logosBytes)
        assertEquals(3000L, breakdown.sportsCacheBytes)
        assertEquals(4000L, breakdown.timeshiftBytes)
        assertEquals(11000L, breakdown.updateCacheBytes)
        assertTrue(breakdown.totalBytes >= 21000L)
        assertTrue(breakdown.isWithinLimit)
    }

    @Test
    fun breakdownLimitCheck() {
        val withinLimit = StorageBreakdown(
            epgDatabaseBytes = 30L * 1024 * 1024,
            channelsDatabaseBytes = 20L * 1024 * 1024,
            epgFilesBytes = 10L * 1024 * 1024,
            logosBytes = 5L * 1024 * 1024,
            sportsCacheBytes = 10L * 1024 * 1024,
            timeshiftBytes = 20L * 1024 * 1024,
            updateCacheBytes = 5L * 1024 * 1024,
            totalBytes = 100L * 1024 * 1024,
        )
        assertTrue(withinLimit.isWithinLimit)
        assertEquals(100.0, withinLimit.totalMb, 0.01)

        val overLimit = withinLimit.copy(
            totalBytes = 125L * 1024 * 1024,
        )
        assertFalse(overLimit.isWithinLimit)
    }

    @Test
    fun timeshiftActiveSessionNotDeletedWhilePlaying() = runBlocking {
        timeshiftDir.mkdirs()
        val oldSession = File(timeshiftDir, "s1_old").apply { mkdirs() }
        File(oldSession, "b0.ts").writeBytes(ByteArray(100))
        oldSession.setLastModified(System.currentTimeMillis() - 60_000)

        val activeSession = File(timeshiftDir, "s2_active").apply { mkdirs() }
        File(activeSession, "b0.ts").writeBytes(ByteArray(100))
        activeSession.setLastModified(System.currentTimeMillis())

        playingState.value = true

        manager.pruneIfNeeded(forceAggressive = true)

        assertTrue("Sesiunea activă trebuie protejată de la ștergere când redarea e pornită", activeSession.exists())
        assertFalse("Sesiunile inactive/vechi trebuie șterse", oldSession.exists())
    }

    @Test
    fun timeshiftAllSessionsDeletedWhenNotPlaying() = runBlocking {
        timeshiftDir.mkdirs()
        val s1 = File(timeshiftDir, "s1").apply { mkdirs() }
        File(s1, "b0.ts").writeBytes(ByteArray(100))
        val s2 = File(timeshiftDir, "s2").apply { mkdirs() }
        File(s2, "b0.ts").writeBytes(ByteArray(100))

        playingState.value = false

        manager.pruneIfNeeded(forceAggressive = true)

        assertFalse("Când redarea este oprită, toate sesiunile timeshift sunt orfane", s1.exists())
        assertFalse(s2.exists())
    }

    @Test
    fun logoEvictionLru() = runBlocking {
        logosDir.mkdirs()
        val now = System.currentTimeMillis()
        for (i in 0 until 300) {
            val f = File(logosDir, "logo$i.img")
            f.writeBytes(ByteArray(10))
            f.setLastModified(now + i)
        }

        manager.pruneIfNeeded(forceAggressive = false)

        val remaining = logosDir.listFiles()?.filter { it.name.endsWith(".img") }?.size ?: 0
        assertTrue("Numărul de sigle trebuie limitat la cel mult 250", remaining <= 250)
        assertFalse("Cele mai vechi sigle trebuie eliminate primele (LRU)", File(logosDir, "logo0.img").exists())
        assertTrue("Cele mai noi sigle trebuie păstrate", File(logosDir, "logo299.img").exists())
    }

    @Test
    fun finishedMatchDetailsPrunedAfter6Hours() = runBlocking {
        val detailsDir = File(sportsDir, "details").apply { mkdirs() }
        val now = System.currentTimeMillis()

        // Meci terminat acum 8 ore (> 6h)
        val finishedMatchEspn = File(detailsDir, "match1-espn.json")
        finishedMatchEspn.writeText("""{"header":{},"state":"post","status":"STATUS_FINAL"}""")
        finishedMatchEspn.setLastModified(now - TimeUnit.HOURS.toMillis(8))
        val finishedMatchStats = File(detailsDir, "match1-stats.json")
        finishedMatchStats.writeText("""{}""")
        finishedMatchStats.setLastModified(now - TimeUnit.HOURS.toMillis(8))

        // Meci activ / neterminat acum 2 ore (< 6h)
        val liveMatchEspn = File(detailsDir, "match2-espn.json")
        liveMatchEspn.writeText("""{"header":{},"state":"in","status":"STATUS_IN_PROGRESS"}""")
        liveMatchEspn.setLastModified(now - TimeUnit.HOURS.toMillis(2))

        manager.pruneIfNeeded(forceAggressive = true)

        assertFalse("Detaliile meciului terminat acum > 6h trebuie șterse", finishedMatchEspn.exists())
        assertFalse("Fișierele asociate meciului terminat trebuie șterse", finishedMatchStats.exists())
        assertTrue("Meciul recent/în desfășurare trebuie păstrat", liveMatchEspn.exists())
    }

    @Test
    fun tempFilesCleaned() = runBlocking {
        epgDir.mkdirs()
        val epgTmp = File(epgDir, "download.tmp").apply { writeBytes(ByteArray(50)) }
        sportsDir.mkdirs()
        val sportsNew = File(sportsDir, "provider.new").apply { writeBytes(ByteArray(50)) }
        logosDir.mkdirs()
        val logoTmp = File(logosDir, "logo.tmp").apply { writeBytes(ByteArray(50)) }

        manager.pruneIfNeeded(forceAggressive = false)

        assertFalse(epgTmp.exists())
        assertFalse(sportsNew.exists())
        assertFalse(logoTmp.exists())
    }

    @Test
    fun epgUnmappedProgrammesPruned() = runBlocking {
        val dao = epgDb.epg()
        val ch1 = dao.insertChannelBlocking(EpgChannelEntity(sourceKey = "s1", xmltvId = "ch1", displayNames = "Canal 1"))
        val ch2 = dao.insertChannelBlocking(EpgChannelEntity(sourceKey = "s1", xmltvId = "ch2", displayNames = "Canal 2"))

        // Doar canalul ch1 este mapat
        dao.insertMap(listOf(EpgMapEntity(channelId = 101L, playlistId = 1L, epgChannelId = ch1)))

        val now = System.currentTimeMillis()
        dao.insertProgrammesBlocking(
            listOf(
                ProgrammeEntity(epgChannelId = ch1, start = now, stop = now + 3600_000, title = "Meci 1", subtitle = null, description = null, category = null),
                ProgrammeEntity(epgChannelId = ch2, start = now, stop = now + 3600_000, title = "Meci 2", subtitle = null, description = null, category = null),
            ),
        )

        manager.pruneIfNeeded(forceAggressive = true)

        val ch1Progs = dao.schedule(ch1, now - 1000)
        val ch2Progs = dao.schedule(ch2, now - 1000)

        assertEquals("Emisiunea canalului mapat trebuie păstrată", 1, ch1Progs.size)
        assertEquals("Emisiunea canalului nemapat trebuie curățată când epg_map e populat", 0, ch2Progs.size)
    }
}
