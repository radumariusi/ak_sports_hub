package ro.ak.sportshub.data

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import ro.ak.sportshub.core.database.AkDatabase
import ro.ak.sportshub.core.database.EpgDatabase

/**
 * Defalcarea spațiului de stocare ocupat de datele locale ale aplicației.
 */
data class StorageBreakdown(
    val epgDatabaseBytes: Long,
    val channelsDatabaseBytes: Long,
    val epgFilesBytes: Long,
    val logosBytes: Long,
    val sportsCacheBytes: Long,
    val timeshiftBytes: Long,
    val updateCacheBytes: Long,
    val totalBytes: Long,
) {
    val totalMb: Double get() = totalBytes / (1024.0 * 1024.0)
    val isWithinLimit: Boolean get() = totalBytes <= StorageManager.HARD_LIMIT_BYTES
}

/**
 * Manager unificat pentru monitorizarea și optimizarea stocării locale sub pragul de 300 MB.
 *
 * Responsabilități:
 * - Auditul mărimii tuturor bazelor de date și directoarelor de cache.
 * - Prunare automată la atingerea pragului de avertizare (240 MB) cu ținta de coborâre sub 240 MB.
 * - Puncte de control WAL (PRAGMA wal_checkpoint(TRUNCATE)) și VACUUM SQLite în afara tranzacțiilor Room.
 * - Protecție strictă a sesiunii active de timeshift în timpul redării stream-urilor.
 */
class StorageManager(
    private val context: Context,
    private val epgDb: EpgDatabase,
    private val appDb: AkDatabase,
    private val playingState: StateFlow<Boolean>,
) {
    companion object {
        val WARNING_THRESHOLD_BYTES = 80L * 1024 * 1024
        val HARD_LIMIT_BYTES = 120L * 1024 * 1024
    }

    val WARNING_THRESHOLD_BYTES get() = Companion.WARNING_THRESHOLD_BYTES
    val HARD_LIMIT_BYTES get() = Companion.HARD_LIMIT_BYTES

    private val epgDir = File(context.noBackupFilesDir, "epg")
    private val logosDir = File(context.noBackupFilesDir, "sigle")
    private val sportsDir = File(context.noBackupFilesDir, "sports")
    private val timeshiftDir = File(context.cacheDir, "timeshift")
    private val updatesDir = File(context.cacheDir, "updates")
    private val importDir = File(context.cacheDir, "import")

    /**
     * Măsoară dimensiunile tuturor fișierelor de baze de date și directoarelor de cache.
     */
    suspend fun audit(): StorageBreakdown = withContext(Dispatchers.IO) {
        val epgDbBytes = databaseSize("ak-epg.db")
        val appDbBytes = databaseSize("ak-sports-hub.db")
        val epgFiles = dirSize(epgDir)
        val logos = dirSize(logosDir)
        val sports = dirSize(sportsDir) + rootSportsFilesSize()
        val timeshift = dirSize(timeshiftDir)
        val updates = dirSize(updatesDir) + dirSize(importDir)
        val total = epgDbBytes + appDbBytes + epgFiles + logos + sports + timeshift + updates

        StorageBreakdown(
            epgDatabaseBytes = epgDbBytes,
            channelsDatabaseBytes = appDbBytes,
            epgFilesBytes = epgFiles,
            logosBytes = logos,
            sportsCacheBytes = sports,
            timeshiftBytes = timeshift,
            updateCacheBytes = updates,
            totalBytes = total,
        )
    }

    /**
     * Curăță datele expirate sau redundante dacă stocarea depășește pragul de 240 MB sau dacă [forceAggressive] e adevărat.
     */
    suspend fun pruneIfNeeded(forceAggressive: Boolean = false): StorageBreakdown = withContext(Dispatchers.IO) {
        var breakdown = audit()
        if (forceAggressive || breakdown.totalBytes >= WARNING_THRESHOLD_BYTES) {
            pruneInternal(aggressive = forceAggressive || breakdown.totalBytes >= HARD_LIMIT_BYTES)
            breakdown = audit()
            // Dacă încă se depășește pragul, forțează o curățare agresivă suplimentară
            if (breakdown.totalBytes >= WARNING_THRESHOLD_BYTES) {
                pruneInternal(aggressive = true)
                breakdown = audit()
            }
        } else {
            routineCleanup()
            breakdown = audit()
        }
        breakdown
    }

    /**
     * Execută wal_checkpoint(TRUNCATE) și VACUUM în afara tranzacțiilor Room.
     */
    suspend fun vacuumAndCheckpoint(): Unit = withContext(Dispatchers.IO) {
        runCatching {
            val db = epgDb.openHelper.writableDatabase
            db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            db.execSQL("VACUUM")
        }
        runCatching {
            val db = appDb.openHelper.writableDatabase
            db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            db.execSQL("VACUUM")
        }
    }

    private suspend fun pruneInternal(aggressive: Boolean) {
        // 1. Fișiere temporare și timeshift (cu protejarea sesiunii active)
        cleanTempFiles()
        cleanTimeshift()

        // 2. Cache-uri descărcări și actualizări
        cleanUpdatesAndImport(aggressive)

        // 3. Cache Sports (detalii, furnizori, meciuri terminate)
        cleanSports(aggressive)

        // 4. Sigle (LRU)
        cleanLogos(if (aggressive) 100 else 250)

        // 5. Fișiere EPG (.tmp sau vechi)
        cleanEpgFiles(aggressive)

        // 6. Curățare baze de date
        cleanDatabases(aggressive)

        // 7. Checkpoint și Vacuum
        vacuumAndCheckpoint()
    }

    private fun routineCleanup() {
        cleanTempFiles()
        cleanTimeshift()
        cleanUpdatesAndImport(aggressive = false)
        cleanLogos(maxFiles = 250)
        cleanEpgFiles(aggressive = false)
    }

    private fun databaseSize(name: String): Long {
        val main = context.getDatabasePath(name) ?: return 0L
        if (!main.exists()) return 0L
        val related = listOf(
            main,
            File(main.path + "-wal"),
            File(main.path + "-shm"),
            File(main.path + "-journal"),
        )
        return related.filter { it.exists() }.sumOf { it.length() }
    }

    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var sum = 0L
        val files = dir.listFiles() ?: return 0L
        for (f in files) {
            sum += if (f.isDirectory) dirSize(f) else f.length()
        }
        return sum
    }

    private fun rootSportsFilesSize(): Long {
        val files = listOf(
            File(context.noBackupFilesDir, "sports-lista.bin"),
            File(context.noBackupFilesDir, "sports-canale.bin"),
            File(context.noBackupFilesDir, "aspect-echipe.txt"),
            File(context.noBackupFilesDir, "nume-catalog.txt"),
        )
        return files.filter { it.exists() }.sumOf { it.length() }
    }

    private fun cleanTempFiles() {
        listOf(epgDir, logosDir, sportsDir, timeshiftDir, updatesDir, importDir).forEach { dir ->
            if (dir.exists()) {
                dir.walkBottomUp().forEach { file ->
                    if (file.isFile && (file.name.endsWith(".tmp") || file.name.endsWith(".new"))) {
                        file.delete()
                    }
                }
            }
        }
    }

    /**
     * Curăță sesiunile timeshift terminate sau orfane.
     * Când playerul rulează activ (playingState.value == true), sesiunea activă este protejată strict.
     */
    private fun cleanTimeshift() {
        if (!timeshiftDir.exists()) return
        val sessions = timeshiftDir.listFiles()?.filter { it.isDirectory } ?: return
        if (sessions.isEmpty()) return

        if (playingState.value) {
            // Sesiunea activă e cea mai recent modificată
            val activeSession = sessions.maxByOrNull { it.lastModified() }
            sessions.forEach { dir ->
                if (dir != activeSession) {
                    dir.deleteRecursively()
                }
            }
        } else {
            // Playerul nu redă nimic: toate directoarele sunt orfane și pot fi șterse
            sessions.forEach { it.deleteRecursively() }
        }
    }

    private fun cleanLogos(maxFiles: Int) {
        if (!logosDir.exists()) return
        val files = logosDir.listFiles()?.filter { it.isFile } ?: return
        val images = files.filter { it.name.endsWith(".img") }
        if (images.size > maxFiles) {
            images.sortedBy { it.lastModified() }
                .take(images.size - maxFiles)
                .forEach { it.delete() }
        }
    }

    private fun cleanSports(aggressive: Boolean) {
        if (!sportsDir.exists()) return
        val now = System.currentTimeMillis()
        val detailsMaxAge = if (aggressive) TimeUnit.HOURS.toMillis(12) else TimeUnit.HOURS.toMillis(24)
        val finishedMatchMaxAge = if (aggressive) TimeUnit.HOURS.toMillis(3) else TimeUnit.HOURS.toMillis(6)
        val providerMaxAge = if (aggressive) TimeUnit.HOURS.toMillis(12) else TimeUnit.HOURS.toMillis(24)

        // 1. sports/details
        val detailsDir = File(sportsDir, "details")
        if (detailsDir.exists()) {
            detailsDir.listFiles()?.forEach { file ->
                val age = now - file.lastModified()
                if (age > detailsMaxAge) {
                    file.delete()
                    return@forEach
                }
                if (age > finishedMatchMaxAge && isFinishedMatchFile(file)) {
                    val base = file.name.substringBefore('-')
                    detailsDir.listFiles()?.filter { it.name.startsWith(base) }?.forEach { it.delete() }
                }
            }
        }

        // 2. sports root files (răspunsuri furnizori)
        sportsDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val isProviderFile = file.name.startsWith("espn-") ||
                    file.name.startsWith("s365-") ||
                    file.name.startsWith("oldb-") ||
                    file.name.startsWith("fotmob-") ||
                    file.name.startsWith("lso-") ||
                    file.name.startsWith("fut-") ||
                    file.name.startsWith("tsdb-") ||
                    file.name.startsWith("off-") ||
                    file.name.startsWith("ls-") ||
                    file.name.startsWith("goal-") ||
                    file.name.startsWith("espncal-")

                if (isProviderFile && (now - file.lastModified() > providerMaxAge)) {
                    file.delete()
                }
            }
        }

        // 3. sports/standings
        val standingsDir = File(sportsDir, "standings")
        if (standingsDir.exists()) {
            standingsDir.listFiles()?.forEach { file ->
                if (file.isFile && (now - file.lastModified() > providerMaxAge)) {
                    file.delete()
                }
            }
        }

        // 4. sports/echipe
        val echipeDir = File(sportsDir, "echipe")
        if (echipeDir.exists()) {
            echipeDir.listFiles()?.forEach { file ->
                if (file.isFile) {
                    val age = now - file.lastModified()
                    val isEmptyJson = file.length() <= 2L
                    if (isEmptyJson || age > TimeUnit.DAYS.toMillis(30)) {
                        file.delete()
                    }
                }
            }
        }
    }

    private fun isFinishedMatchFile(file: File): Boolean {
        if (!file.name.endsWith("-espn.json")) return false
        return runCatching {
            val text = file.readText()
            text.contains("\"state\":\"post\"") || text.contains("\"STATUS_FINAL\"") || text.contains("\"Final\"")
        }.getOrDefault(false)
    }

    private fun cleanUpdatesAndImport(aggressive: Boolean) {
        val now = System.currentTimeMillis()
        if (updatesDir.exists()) {
            val maxAge = if (aggressive) 0L else TimeUnit.HOURS.toMillis(1)
            updatesDir.listFiles()?.forEach { file ->
                if (now - file.lastModified() >= maxAge) {
                    file.delete()
                }
            }
        }
        if (importDir.exists()) {
            val maxAge = if (aggressive) 0L else TimeUnit.HOURS.toMillis(6)
            importDir.listFiles()?.forEach { file ->
                if (now - file.lastModified() >= maxAge) {
                    file.delete()
                }
            }
        }
    }

    private fun cleanEpgFiles(aggressive: Boolean) {
        if (!epgDir.exists()) return
        val now = System.currentTimeMillis()
        val maxAge = if (aggressive) TimeUnit.DAYS.toMillis(2) else TimeUnit.DAYS.toMillis(3)
        epgDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".tmp") || now - file.lastModified() > maxAge) {
                file.delete()
            }
        }
    }

    private suspend fun cleanDatabases(aggressive: Boolean) {
        val now = System.currentTimeMillis()
        val epgHours = if (aggressive) 6 else 12
        val cutoff = now - TimeUnit.HOURS.toMillis(epgHours.toLong())

        runCatching { epgDb.epg().deleteEndedBefore(cutoff) }
        runCatching { epgDb.epg().deleteUnmappedProgrammes() }
        runCatching { appDb.channels().deleteOrphanFts() }
    }
}
