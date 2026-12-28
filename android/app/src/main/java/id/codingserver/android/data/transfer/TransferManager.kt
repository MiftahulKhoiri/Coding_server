package id.codingserver.android.data.transfer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Antrean unggah/unduh. Satu transfer sekaligus (server bisa berupa Pi 3 dengan kartu SD). File yang bentrok menunggu
 * jawaban tanpa menahan antrean di belakangnya.
 *
 * [scope] harus berjalan di satu thread (viewModelScope = Main) dan semua fungsi dipanggil dari thread itu;
 * hanya laporan progres yang datang dari thread IO.
 */
class TransferManager(private val scope: CoroutineScope, private val gate: () -> ProgressGate = { ProgressGate() }) {
    private sealed interface Work {
        class Up(val api: TransferApi, val source: UploadSource) : Work
        class Down(val api: TransferApi, val path: String, val zip: Boolean, val sink: DownloadSink) : Work
    }

    private val _items = MutableStateFlow<List<TransferItem>>(emptyList())
    val items: StateFlow<List<TransferItem>> = _items.asStateFlow()

    /** Item yang baru selesai/gagal/dilewati/dibatalkan. */
    private val _finished = MutableSharedFlow<TransferItem>(extraBufferCapacity = 256)
    val finished: SharedFlow<TransferItem> = _finished.asSharedFlow()

    private val works = HashMap<Long, Work>()
    private val policies = HashMap<Long, ConflictPolicy>()
    private val batchChoice = HashMap<Long, ConflictChoice>()
    private var nextId = 1L
    private var worker: Job? = null
    private var running: Pair<Long, Job>? = null

    fun upload(api: TransferApi, projectId: String, projectName: String, folder: String, sources: List<UploadSource>): Long {
        dropOld()
        val batch = nextId++
        val place = if (folder.isEmpty()) projectName else "$projectName/$folder"
        add(sources.map { s ->
            val id = nextId++
            works[id] = Work.Up(api, s)
            TransferItem(id, batch, TransferDirection.UPLOAD, s.name, place, projectId, folder, total = s.size)
        })
        return batch
    }

    fun download(api: TransferApi, projectId: String, projectName: String, path: String, zip: Boolean, name: String,
                 sink: DownloadSink, size: Long = -1, shareWhenDone: Boolean = false): Long {
        dropOld()
        val id = nextId++
        works[id] = Work.Down(api, path, zip, sink)
        add(listOf(TransferItem(id, id, TransferDirection.DOWNLOAD, name, if (path.isEmpty()) projectName else "$projectName/$path",
            projectId, path.substringBeforeLast('/', ""), total = if (zip) -1 else size, canRetry = sink.reusable,
            shareWhenDone = shareWhenDone)))
        return id
    }

    fun cancel(id: Long) {
        if (item(id)?.status?.active != true) return
        // Status diubah dulu: runOne tidak lagi menyentuh item yang sudah tidak RUNNING.
        finish(id) { it.copy(status = TransferStatus.CANCELLED) }
        running?.takeIf { it.first == id }?.second?.cancel()
    }

    fun cancelAll() = _items.value.filter { it.status.active }.map { it.id }.forEach(::cancel)

    fun retry(id: Long) {
        val it = item(id) ?: return
        if (!it.canRetry || (it.status != TransferStatus.FAILED && it.status != TransferStatus.CANCELLED)) return
        requeue(id)
    }

    /** Jawaban untuk file yang namanya sudah ada; [applyToAll] berlaku untuk sisa file dalam pilihan yang sama. */
    fun resolve(id: Long, choice: ConflictChoice, applyToAll: Boolean) {
        val target = item(id)?.takeIf { it.status == TransferStatus.CONFLICT } ?: return
        if (applyToAll) batchChoice[target.batchId] = choice
        val also = if (!applyToAll) emptyList() else _items.value.filter {
            it.batchId == target.batchId && it.id != id && it.status == TransferStatus.CONFLICT && allowed(choice, it.canReplace)
        }
        (listOf(target) + also).forEach { apply(it.id, choice) }
    }

    fun clearFinished() {
        _items.update { l -> l.filter { it.status.active } }
        val left = _items.value
        works.keys.retainAll(left.map { it.id }.toSet())
        policies.keys.retainAll(works.keys)
        batchChoice.keys.retainAll(left.map { it.batchId }.toSet())
    }

    // ---------- internal ----------
    private fun item(id: Long) = _items.value.firstOrNull { it.id == id }

    private fun edit(id: Long, f: (TransferItem) -> TransferItem) =
        _items.update { l -> l.map { if (it.id == id) f(it) else it } }

    private fun finish(id: Long, f: (TransferItem) -> TransferItem) {
        edit(id, f)
        item(id)?.let { _finished.tryEmit(it) }
    }

    /** Kelompok baru: baris lama yang sudah selesai tidak ditumpuk selamanya. Dipanggil SEBELUM mendaftarkan yang baru. */
    private fun dropOld() { if (_items.value.none { it.status.active }) clearFinished() }

    private fun add(new: List<TransferItem>) {
        _items.update { it + new }
        pump()
    }

    private fun requeue(id: Long) {
        edit(id) { it.copy(status = TransferStatus.QUEUED, error = null, done = 0) }
        pump()
    }

    private fun allowed(choice: ConflictChoice, canReplace: Boolean) = canReplace || choice != ConflictChoice.REPLACE

    private fun apply(id: Long, choice: ConflictChoice) {
        when (choice) {
            ConflictChoice.SKIP -> finish(id) { it.copy(status = TransferStatus.SKIPPED) }
            ConflictChoice.REPLACE -> { policies[id] = ConflictPolicy.OVERWRITE; requeue(id) }
            ConflictChoice.RENAME -> { policies[id] = ConflictPolicy.RENAME; requeue(id) }
        }
    }

    private fun pump() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            while (true) {
                val next = _items.value.firstOrNull { it.status == TransferStatus.QUEUED } ?: break
                edit(next.id) { it.copy(status = TransferStatus.RUNNING, error = null, done = 0) }
                val job = launch { runOne(next) }
                running = next.id to job
                job.join()
                running = null
            }
        }
    }

    private suspend fun runOne(start: TransferItem) {
        val id = start.id
        val work = works[id] ?: return finish(id) { it.copy(status = TransferStatus.FAILED, error = "Data transfer hilang") }
        val g = gate()
        val progress: OnProgress = { done, total ->
            if (g.pass(done, total)) edit(id) {
                if (it.status == TransferStatus.RUNNING) it.copy(done = done, total = if (total >= 0) total else it.total) else it
            }
        }
        try {
            when (work) {
                is Work.Up -> {
                    val r = work.api.upload(start.projectId, start.folder, work.source, policies[id] ?: ConflictPolicy.ERROR, progress)
                    done(id) { it.copy(name = r.name, done = r.size, total = r.size) }
                }
                is Work.Down -> {
                    val s = work.api.download(start.projectId, work.path, work.zip, work.sink, progress)
                    done(id) { it.copy(name = s.name, savedUri = s.uri, savedMime = s.mime, total = if (it.total < 0) it.done else it.total) }
                }
            }
        } catch (e: CancellationException) {
            throw e // status sudah diatur cancel()
        } catch (e: Throwable) {
            if (item(id)?.status != TransferStatus.RUNNING) return
            val err = TransferApi.describe(e)
            if (err.code == "file_exists" || err.code == "folder_exists") {
                val canReplace = err.code == "file_exists"
                val known = batchChoice[start.batchId]?.takeIf { allowed(it, canReplace) }
                edit(id) { it.copy(status = TransferStatus.CONFLICT, canReplace = canReplace, done = 0) }
                if (known != null) apply(id, known)
            } else finish(id) { it.copy(status = TransferStatus.FAILED, error = err.message) }
        }
    }

    private fun done(id: Long, f: (TransferItem) -> TransferItem) {
        if (item(id)?.status == TransferStatus.RUNNING) finish(id) { f(it).copy(status = TransferStatus.DONE, error = null) }
    }
}
