package ro.ak.sportshub.data

import android.content.Context
import androidx.room.Room
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ro.ak.sportshub.capturi.CapturiApp
import ro.ak.sportshub.core.database.AkDatabase
import ro.ak.sportshub.core.database.EpgDatabase

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = CapturiApp::class)
class StorageManagerStressTest {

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

    // 1. Behavior when storage exceeds 300 MB
    @Test
    fun storageExceedingHardLimitTriggersAggressivePruneAndEnforcesLimit() = runBlocking {
        epgDir.mkdirs()
        logosDir.mkdirs()
        sportsDir.mkdirs()
        updatesDir.mkdirs()
        importDir.mkdirs()

        val now = System.currentTimeMillis()

        // Creăm multe sigle vechi (> 500)
        for (i in 0 until 400) {
            val f = File(logosDir, "logo_$i.img")
            f.writeBytes(ByteArray(2000))
            f.setLastModified(now - TimeUnit.DAYS.toMillis(10) + i)
        }

        // Creăm descărcări mari vechi de actualizări și import
        val oldUpdate = File(updatesDir, "update_old.apk").apply {
            writeBytes(ByteArray(100_000))
            setLastModified(now - TimeUnit.HOURS.toMillis(2))
        }
        val oldImport = File(importDir, "import_old.m3u").apply {
            writeBytes(ByteArray(100_000))
            setLastModified(now - TimeUnit.HOURS.toMillis(10))
        }

        // Creăm fișiere de detalii meciuri terminate vechi
        val detailsDir = File(sportsDir, "details").apply { mkdirs() }
        val oldFinishedMatch = File(detailsDir, "match_old-espn.json").apply {
            writeText("""{"state":"post","status":"STATUS_FINAL"}""")
            setLastModified(now - TimeUnit.HOURS.toMillis(8))
        }
        val oldMatchStats = File(detailsDir, "match_old-stats.json").apply {
            writeText("""{"stats":[]}""")
            setLastModified(now - TimeUnit.HOURS.toMillis(8))
        }

        // Creăm fișiere temporare
        val tmpFile1 = File(epgDir, "temp_epg.tmp").apply { writeBytes(ByteArray(5000)) }
        val tmpFile2 = File(sportsDir, "temp_sports.new").apply { writeBytes(ByteArray(5000)) }

        // Executăm prunarea agresivă (simulând depășirea pragului sau curățare forțată)
        val breakdown = manager.pruneIfNeeded(forceAggressive = true)

        assertNotNull(breakdown)
        assertTrue("Amprenta totală trebuie să fie în limitele admise (<= 120 MB)", breakdown.isWithinLimit)
        assertTrue("Amprenta totală trebuie să fie sub 120 MB", breakdown.totalBytes <= 120L * 1024 * 1024)
        assertEquals(80L * 1024 * 1024, StorageManager.WARNING_THRESHOLD_BYTES)
        assertEquals(120L * 1024 * 1024, StorageManager.HARD_LIMIT_BYTES)

        // Verificăm eliminările agresive
        assertFalse("Fișierele temporare .tmp trebuie curățate", tmpFile1.exists())
        assertFalse("Fișierele temporare .new trebuie curățate", tmpFile2.exists())
        assertFalse("Actualizările vechi trebuie curățate la agresiv", oldUpdate.exists())
        assertFalse("Importurile vechi trebuie curățate la agresiv", oldImport.exists())
        assertFalse("Detaliile meciurilor terminate vechi trebuie curățate", oldFinishedMatch.exists())
        assertFalse("Statisticile meciurilor terminate vechi trebuie curățate", oldMatchStats.exists())

        // Siglele trebuie reduse agresiv sub 100
        val remainingLogos = logosDir.listFiles()?.filter { it.name.endsWith(".img") }?.size ?: 0
        assertTrue("La curățare agresivă, siglele sunt reduse la max 100 (rămase: $remainingLogos)", remainingLogos <= 100)
    }

    // 2. Behavior when database is empty or encountering maintenance errors
    @Test
    fun maintenanceRunsSafelyOnEmptyOrClosedDatabasesWithoutCrashing() = runBlocking {
        // Rulare pe baze goale
        manager.vacuumAndCheckpoint()
        var breakdown = manager.audit()
        assertTrue(breakdown.isWithinLimit)

        // Închidem una din baze pentru a simula blocaj / stare inaccesibilă
        appDb.close()

        // Nu trebuie să arunce excepție, runCatching protejează procesul de mentenanță
        manager.vacuumAndCheckpoint()
        breakdown = manager.pruneIfNeeded(forceAggressive = true)
        assertNotNull(breakdown)
    }

    // 3. Active timeshift protection probe
    @Test
    fun activeTimeshiftSessionNeverDeletedDuringAggressivePruneWhilePlaying() = runBlocking {
        timeshiftDir.mkdirs()

        val now = System.currentTimeMillis()

        val oldSession1 = File(timeshiftDir, "session_orphan_1").apply { mkdirs() }
        File(oldSession1, "chunk0.ts").writeBytes(ByteArray(10_000))
        oldSession1.setLastModified(now - TimeUnit.HOURS.toMillis(2))

        val oldSession2 = File(timeshiftDir, "session_orphan_2").apply { mkdirs() }
        File(oldSession2, "chunk0.ts").writeBytes(ByteArray(10_000))
        oldSession2.setLastModified(now - TimeUnit.MINUTES.toMillis(30))

        val activeSession = File(timeshiftDir, "session_active_stream").apply { mkdirs() }
        File(activeSession, "chunk_live.ts").writeBytes(ByteArray(50_000))
        activeSession.setLastModified(now)

        // Playerul redă activ
        playingState.value = true

        // Forțăm prunare agresivă
        manager.pruneIfNeeded(forceAggressive = true)

        // Sesiunea activă trebuie păstrată intactă
        assertTrue("Directorul sesiunii active de timeshift nu trebuie șters în timpul redării", activeSession.exists())
        assertTrue("Fișierele chunk din sesiunea activă nu trebuie șterse", File(activeSession, "chunk_live.ts").exists())

        // Sesiunile vechi orfane trebuie șterse
        assertFalse("Sesiunile orfane vechi trebuie șterse", oldSession1.exists())
        assertFalse("Sesiunile orfane vechi trebuie șterse", oldSession2.exists())

        // Când redarea se oprește (playerul trece pe pauză/oprire)
        playingState.value = false

        // La o nouă verificare, sesiunea devine inactivă și este curățată
        manager.pruneIfNeeded(forceAggressive = true)
        assertFalse("După oprirea redării, sesiunea timeshift inactivă poate fi curățată", activeSession.exists())
    }

    // 4. Concurență: apeluri simultane pe audit și prune
    @Test
    fun concurrentAuditAndPruneOperationsDoNotDeadlockOrThrow() = runBlocking {
        timeshiftDir.mkdirs()
        logosDir.mkdirs()

        // Lansăm operațiuni concurente de audit și prunare
        val jobs = (1..10).map { i ->
            async {
                if (i % 2 == 0) {
                    manager.audit()
                } else {
                    manager.pruneIfNeeded(forceAggressive = false)
                }
            }
        }

        val results = jobs.awaitAll()
        assertEquals(10, results.size)
        results.forEach { assertNotNull(it) }
    }
}
