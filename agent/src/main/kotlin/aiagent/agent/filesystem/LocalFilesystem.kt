package aiagent.agent.filesystem

import aiagent.agent.approval.ApprovalEffect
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
    data class PendingWrite(val message: String) : FileOutcome
}

class FileWriteFailed : Exception()

/**
 * Pliki tylko w jednym katalogu. Ścieżka poza nim, także przez `..` i dowiązanie, jest odmową.
 * Zapis trafia do zatwierdzeń i zmienia dysk dopiero w [commitApproved].
 */
class LocalFilesystem(
    root: Path,
    private val approvals: WriteApprovalSink,
) : FilesystemGateway, ApprovalEffect {
    private val root: Path = root.toAbsolutePath().normalize()
    private val pending = LinkedHashMap<String, StagedWrite>()
    private val gate = Any()

    override val sourceId: String = this.root.toString()

    fun read(path: String): FileOutcome {
        val target = try {
            resolve(path)
        } catch (_: FileRefused) {
            log.info("read_file odmówił ścieżki poza dozwolonym katalogiem")
            return FileOutcome.Refused(OUTSIDE)
        }
        return try {
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS) && !Files.exists(target)) {
                FileOutcome.Refused(MISSING)
            } else if (!Files.isRegularFile(target)) {
                FileOutcome.Refused(NOT_A_FILE)
            } else if (Files.size(target) > MAX_BYTES) {
                FileOutcome.Refused(TOO_LARGE)
            } else {
                log.info("read_file odczytał plik w dozwolonym katalogu")
                FileOutcome.Read(Files.readString(target, UTF_8))
            }
        } catch (_: IOException) {
            FileOutcome.Refused(UNREADABLE)
        }
    }

    fun stageWrite(path: String, content: String): FileOutcome {
        if (content.length > MAX_CHARS) return FileOutcome.Refused(TOO_LARGE)
        val relative = try {
            relativeInside(resolve(path))
        } catch (_: FileRefused) {
            log.info("write_file odmówił ścieżki poza dozwolonym katalogiem")
            return FileOutcome.Refused(OUTSIDE)
        } catch (_: IOException) {
            return FileOutcome.Refused(OUTSIDE)
        }
        val target = try {
            resolve(relative)
        } catch (_: FileRefused) {
            return FileOutcome.Refused(OUTSIDE)
        }
        if (Files.isDirectory(target)) return FileOutcome.Refused(NOT_A_FILE)
        val id = approvals.record("Zapis pliku ${relative.take(TITLE_LIMIT)}")
        synchronized(gate) {
            pending[id] = StagedWrite(relative, content)
        }
        log.info("write_file czeka na zatwierdzenie")
        return FileOutcome.PendingWrite(
            "Zapis pliku nie został wykonany. Czeka na zatwierdzenie: $APPROVALS_PAGE_URL",
        )
    }

    override suspend fun commit(id: String) {
        commitApproved(id)
    }

    fun commitApproved(id: String) {
        val staged = synchronized(gate) { pending[id] } ?: return
        try {
            val target = resolve(staged.relativePath)
            val parent = target.parent ?: throw FileRefused()
            Files.createDirectories(parent)
            val tmp = Files.createTempFile(parent, ".pending-", ".tmp")
            try {
                Files.writeString(
                    tmp,
                    staged.content,
                    UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING,
                )
                try {
                    Files.move(
                        tmp,
                        target,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (error: IOException) {
                Files.deleteIfExists(tmp)
                throw error
            }
        } catch (_: FileRefused) {
            throw FileWriteFailed()
        } catch (_: IOException) {
            throw FileWriteFailed()
        }
        synchronized(gate) { pending.remove(id) }
        log.info("write_file wykonał zatwierdzony zapis")
    }

    override fun discard(id: String) {
        synchronized(gate) { pending.remove(id) }
    }

    private fun relativeInside(target: Path): String {
        val rootReal = root.toRealPath()
        val relative = rootReal.relativize(target).toString()
        if (relative.isEmpty() || relative == ".." || relative.startsWith("../") || relative.startsWith("..\\")) {
            throw FileRefused()
        }
        return relative
    }

    private fun resolve(raw: String): Path {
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
        if (!real.startsWith(rootReal)) throw FileRefused()
        return real
    }

    private data class StagedWrite(val relativePath: String, val content: String)

    private class FileRefused : Exception()

    companion object {
        private val log = LoggerFactory.getLogger(LocalFilesystem::class.java)
        private val UTF_8 = StandardCharsets.UTF_8
        private const val MAX_BYTES: Long = 1_048_576
        private const val MAX_CHARS: Int = 1_048_576
        private const val TITLE_LIMIT: Int = 180
        private const val OUTSIDE: String = "Odmowa: ścieżka jest poza dozwolonym katalogiem."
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
