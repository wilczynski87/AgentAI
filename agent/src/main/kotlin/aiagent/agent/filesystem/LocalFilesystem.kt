package aiagent.agent.filesystem

import aiagent.agent.approval.ApprovalEffect
import aiagent.agent.approval.READ_ALREADY
import aiagent.agent.approval.READ_ASK
import aiagent.agent.approval.READ_TITLE
import aiagent.agent.approval.REPEATED_STEP
import aiagent.agent.approval.RequestPermit
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.ArrayDeque

sealed interface FileOutcome {
    data class Read(val text: String) : FileOutcome
    data class Refused(val message: String) : FileOutcome
    data class PendingRead(val message: String) : FileOutcome
    data class PendingWrite(val message: String) : FileOutcome
}

class FileWriteFailed : Exception()

class FileReadFailed : Exception()

/**
 * W rozmowie pierwszy odczyt czeka na jedno zatwierdzenie. Kolejne odczyty tej rozmowy nie pytają.
 * Każdy zapis pyta osobno. Bez rozmowy odczyt rusza od razu.
 */
class LocalFilesystem(
    root: Path,
    private val approvals: WriteApprovalSink,
    private val outsideReads: WriteApprovalSink = approvals,
    private val onOutput: (id: String, output: String) -> Unit = { _, _ -> },
    private val permit: RequestPermit? = null,
) : FilesystemGateway, ApprovalEffect {
    private val root: Path = root.toAbsolutePath().normalize()
    private val pending = LinkedHashMap<String, MutableList<Staged>>()
    private val pendingReads = LinkedHashMap<String, Path>()
    private val gate = Any()

    override val sourceId: String = this.root.toString()

    fun read(path: String): FileOutcome {
        val located = try {
            locate(path)
        } catch (_: FileRefused) {
            log.info("read_file odmówił nieprawidłowej ścieżki")
            return FileOutcome.Refused(INVALID)
        }
        val target = when (located) {
            is Location.Inside -> located.real
            is Location.Outside -> located.real
        }
        val refused = inspect(target)
        if (refused != null) return refused
        val step = target.toString().take(TITLE_LIMIT)
        if (permit?.repeated("read:$step") == true) {
            log.info("read_file zatrzymał powtórzony krok")
            return FileOutcome.Refused(REPEATED_STEP)
        }
        val held = permit ?: return readText(target)
        return when (val turn = held.takeReadTurn { outsideReads.record(READ_TITLE) }) {
            RequestPermit.ReadTurn.Now -> {
                log.info("read_file odczytał plik")
                readText(target)
            }
            RequestPermit.ReadTurn.Waiting -> {
                log.info("read_file nie pyta drugi raz w tej rozmowie")
                FileOutcome.PendingRead(READ_ALREADY)
            }
            is RequestPermit.ReadTurn.First -> {
                synchronized(gate) { pendingReads[turn.id] = target }
                log.info("read_file czeka na jedno zatwierdzenie odczytu")
                FileOutcome.PendingRead(READ_ASK)
            }
        }
    }

    fun stageWrite(path: String, content: String): FileOutcome {
        if (content.length > MAX_CHARS) return FileOutcome.Refused(TOO_LARGE)
        val located = try {
            locate(path)
        } catch (_: FileRefused) {
            log.info("write_file odmówił nieprawidłowej ścieżki")
            return FileOutcome.Refused(INVALID)
        }
        return when (located) {
            is Location.Inside -> stageInsideWrite(located.real, content)
            is Location.Outside -> stageOutsideWrite(located.real, content)
        }
    }

    override suspend fun commit(id: String) {
        commitApproved(id)
        val target = synchronized(gate) { pendingReads[id] } ?: return
        val text = readNow(target)
        onOutput(id, text)
        synchronized(gate) { pendingReads.remove(id) }
        permit?.finish(id)
        log.info("read_file wykonał zatwierdzony odczyt")
    }

    fun commitApproved(id: String) {
        val staged = synchronized(gate) { pending.remove(id) } ?: return
        for (item in staged) {
            when (item) {
                is Staged.InsideWrite -> writeInside(item)
                is Staged.OutsideWrite -> writeAt(item.path, item.content)
            }
        }
        log.info("write_file wykonał zatwierdzony zapis")
    }

    override fun discard(id: String) {
        synchronized(gate) {
            pending.remove(id)
            pendingReads.remove(id)
        }
        permit?.clear(id)
    }

    private fun inspect(target: Path): FileOutcome.Refused? = try {
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS) && !Files.exists(target)) {
            FileOutcome.Refused(MISSING)
        } else if (!Files.isRegularFile(target)) {
            FileOutcome.Refused(NOT_A_FILE)
        } else if (Files.size(target) > MAX_BYTES) {
            FileOutcome.Refused(TOO_LARGE)
        } else {
            null
        }
    } catch (_: IOException) {
        FileOutcome.Refused(UNREADABLE)
    }

    private fun readText(target: Path): FileOutcome = try {
        FileOutcome.Read(readNow(target))
    } catch (_: FileReadFailed) {
        FileOutcome.Refused(UNREADABLE)
    }

    private fun stageInsideWrite(target: Path, content: String): FileOutcome {
        if (Files.isDirectory(target)) return FileOutcome.Refused(NOT_A_FILE)
        val relative = try {
            relativeInside(target)
        } catch (_: FileRefused) {
            return FileOutcome.Refused(INVALID)
        }
        if (permit?.repeated("write:$relative") == true) {
            log.info("write_file zatrzymał powtórzony krok")
            return FileOutcome.Refused(REPEATED_STEP)
        }
        return stageChange(
            "Zapis pliku ${relative.take(TITLE_LIMIT)}",
            Staged.InsideWrite(relative, content),
        )
    }

    private fun stageOutsideWrite(target: Path, content: String): FileOutcome {
        val step = target.toString().take(TITLE_LIMIT)
        if (permit?.repeated("write-outside:$step") == true) {
            log.info("write_file zatrzymał powtórzony krok")
            return FileOutcome.Refused(REPEATED_STEP)
        }
        return stageChange("Zapis poza katalogiem $step", Staged.OutsideWrite(target, content))
    }

    private fun stageChange(title: String, staged: Staged): FileOutcome.PendingWrite {
        val id = approvals.record(title)
        synchronized(gate) { pending[id] = mutableListOf(staged) }
        log.info("write_file czeka na zatwierdzenie")
        return pendingWriteMessage()
    }

    private fun pendingWriteMessage(): FileOutcome.PendingWrite = FileOutcome.PendingWrite(
        "Zapis pliku nie został wykonany. Czeka na zatwierdzenie: $APPROVALS_PAGE_URL",
    )

    private fun writeInside(staged: Staged.InsideWrite) {
        val target = try {
            resolveInside(staged.relativePath)
        } catch (_: FileRefused) {
            throw FileWriteFailed()
        }
        writeAt(target, staged.content)
    }

    private fun writeAt(target: Path, content: String) {
        try {
            if (Files.isDirectory(target)) throw FileWriteFailed()
            val parent = target.parent ?: throw FileWriteFailed()
            Files.createDirectories(parent)
            val tmp = Files.createTempFile(parent, ".pending-", ".tmp")
            try {
                Files.writeString(tmp, content, UTF_8, StandardOpenOption.TRUNCATE_EXISTING)
                try {
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (error: IOException) {
                Files.deleteIfExists(tmp)
                throw error
            }
        } catch (_: FileWriteFailed) {
            throw FileWriteFailed()
        } catch (_: IOException) {
            throw FileWriteFailed()
        }
    }

    private fun readNow(target: Path): String = try {
        if (!Files.isRegularFile(target) || Files.size(target) > MAX_BYTES) throw FileReadFailed()
        Files.readString(target, UTF_8)
    } catch (_: FileReadFailed) {
        throw FileReadFailed()
    } catch (_: IOException) {
        throw FileReadFailed()
    }

    private fun relativeInside(target: Path): String {
        val rootReal = root.toRealPath()
        val relative = rootReal.relativize(target).toString()
        if (relative.isEmpty() || relative == ".." || relative.startsWith("../") || relative.startsWith("..\\")) {
            throw FileRefused()
        }
        return relative
    }

    private fun resolveInside(raw: String): Path {
        val located = locate(raw)
        if (located !is Location.Inside) throw FileRefused()
        return located.real
    }

    private fun locate(raw: String): Location {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || '\u0000' in trimmed) throw FileRefused()
        val rootReal = try {
            root.toRealPath()
        } catch (_: IOException) {
            throw FileRefused()
        }
        if (!Files.isDirectory(rootReal)) throw FileRefused()
        val candidate = Path.of(trimmed)
        val absolute = if (candidate.isAbsolute) {
            candidate.normalize()
        } else {
            rootReal.resolve(candidate).normalize()
        }
        val real = try {
            canonicalize(absolute)
        } catch (_: IOException) {
            throw FileRefused()
        }
        return if (real.startsWith(rootReal)) Location.Inside(real) else Location.Outside(real)
    }

    private sealed interface Location {
        class Inside(val real: Path) : Location
        class Outside(val real: Path) : Location
    }

    private sealed interface Staged {
        class InsideWrite(val relativePath: String, val content: String) : Staged
        class OutsideWrite(val path: Path, val content: String) : Staged
    }

    private class FileRefused : Exception()

    companion object {
        private val log = LoggerFactory.getLogger(LocalFilesystem::class.java)
        private val UTF_8 = StandardCharsets.UTF_8
        private const val MAX_BYTES: Long = 1_048_576
        private const val MAX_CHARS: Int = 1_048_576
        private const val TITLE_LIMIT: Int = 180
        private const val INVALID: String = "Odmowa: ścieżka jest pusta albo nieprawidłowa."
        private const val MISSING: String = "Odmowa: nie ma takiego pliku."
        private const val NOT_A_FILE: String = "Odmowa: to nie jest plik w dozwolonym katalogu."
        private const val TOO_LARGE: String = "Odmowa: plik jest za duży."
        private const val UNREADABLE: String = "Odmowa: nie można odczytać pliku."
        private const val APPROVALS_PAGE_URL: String = "http://localhost:8080/approvals"
    }
}

fun allowedFilesRoot(
    env: (String) -> String?,
    workingDirectory: Path = Path.of(System.getProperty("user.dir")),
): Path {
    val configured = env("ALLOWED_FILES_DIR")?.trim().orEmpty()
    val chosen = if (configured.isEmpty()) workingDirectory else Path.of(configured)
    return chosen.toAbsolutePath().normalize()
}

private fun canonicalize(path: Path): Path {
    val normalized = path.normalize()
    if (Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)) {
        return normalized.toRealPath()
    }
    val missing = ArrayDeque<String>()
    var cursor = normalized
    while (cursor.parent != null && !Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
        val name = cursor.fileName?.toString() ?: break
        missing.addFirst(name)
        cursor = cursor.parent
    }
    if (!Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) return normalized
    var resolved = cursor.toRealPath()
    for (name in missing) {
        resolved = resolved.resolve(name)
    }
    return resolved.normalize()
}

fun replyWithFileText(reply: String, readText: String?): String {
    val line = readText
        ?.lineSequence()
        ?.firstOrNull { it.isNotBlank() }
        ?.trim()
        ?.take(180)
        .orEmpty()
    if (line.isEmpty() || line in reply) return reply
    val body = reply.trimEnd()
    return if (body.isEmpty()) line else "$body\n$line"
}
