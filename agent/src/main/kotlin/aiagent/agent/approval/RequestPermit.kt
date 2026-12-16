package aiagent.agent.approval

/**
 * Jedno żądanie zatrzymuje powtórzony krok.
 * Jedna rozmowa ma jedno zatwierdzenie odczytu. Po nim kolejne odczyty nie pytają.
 * Zapis, usunięcie i instalacja pytają za każdym razem.
 */
class RequestPermit {
    private val gate = Any()
    private val seen = HashSet<String>()
    private val internetByRequest = HashMap<String, String>()
    private val terminalByRequest = HashMap<String, String>()
    private val readByChat = HashMap<String, String>()
    private val granted = HashSet<String>()
    private val fetches = HashMap<String, MutableList<String>>()
    private val commands = HashMap<String, MutableList<String>>()

    /** Pierwszy raz zwraca fałsz. Drugi raz ten sam krok w tym żądaniu zwraca prawdę. */
    fun repeated(step: String): Boolean {
        val key = CurrentRequest.key() ?: return false
        val token = key + "\u0000" + step
        return synchronized(gate) { !seen.add(token) }
    }

    fun internetGate(): Gate {
        val key = CurrentRequest.key() ?: return Gate.NONE
        return synchronized(gate) { gateOf(internetByRequest[key]) }
    }

    fun terminalGate(): Gate {
        val key = CurrentRequest.key() ?: return Gate.NONE
        return synchronized(gate) { gateOf(terminalByRequest[key]) }
    }

    /**
     * Jedno zatwierdzenie odczytu na rozmowę.
     * Bez rozmowy odczyt rusza od razu. Drugi raz w tej samej rozmowie nie zakłada nowego wiersza.
     */
    fun takeReadTurn(create: () -> String): ReadTurn {
        val chat = CurrentRequest.chatId() ?: return ReadTurn.Now
        return synchronized(gate) {
            val existing = readByChat[chat]
            when {
                existing == null -> {
                    val id = create()
                    readByChat[chat] = id
                    ReadTurn.First(id)
                }
                existing in granted -> ReadTurn.Now
                else -> ReadTurn.Waiting
            }
        }
    }

    fun beginInternet(id: String) {
        val key = CurrentRequest.key() ?: return
        synchronized(gate) { internetByRequest[key] = id }
    }

    fun beginTerminal(id: String) {
        val key = CurrentRequest.key() ?: return
        synchronized(gate) { terminalByRequest[key] = id }
    }

    fun queueFetch(url: String) {
        val key = CurrentRequest.key() ?: return
        synchronized(gate) {
            val id = internetByRequest[key] ?: return
            fetches.getOrPut(id) { mutableListOf() }.add(url)
        }
    }

    fun queueCommand(command: String) {
        val key = CurrentRequest.key() ?: return
        synchronized(gate) {
            val id = terminalByRequest[key] ?: return
            commands.getOrPut(id) { mutableListOf() }.add(command)
        }
    }

    fun peekFetches(id: String): List<String> = synchronized(gate) { fetches[id].orEmpty().toList() }

    fun peekCommands(id: String): List<String> = synchronized(gate) { commands[id].orEmpty().toList() }

    fun finish(id: String) {
        synchronized(gate) {
            granted.add(id)
            fetches.remove(id)
            commands.remove(id)
        }
    }

    fun clear(id: String) {
        synchronized(gate) {
            fetches.remove(id)
            commands.remove(id)
            granted.remove(id)
            internetByRequest.entries.removeIf { it.value == id }
            terminalByRequest.entries.removeIf { it.value == id }
            readByChat.entries.removeIf { it.value == id }
        }
    }

    sealed class ReadTurn {
        data object Now : ReadTurn()
        data object Waiting : ReadTurn()
        data class First(val id: String) : ReadTurn()
    }

    private fun gateOf(id: String?): Gate = when {
        id == null -> Gate.NONE
        id in granted -> Gate.GRANTED
        else -> Gate.PENDING
    }

    enum class Gate {
        NONE,
        PENDING,
        GRANTED,
    }
}

const val REPEATED_STEP: String = "Ten sam krok się powtarza. Zatrzymuję się."

const val INTERNET_ALREADY: String =
    "To żądanie ma już jedną zgodę na internet. Tej strony nie pytam drugi raz."

const val TERMINAL_ALREADY: String =
    "To żądanie ma już jedną zgodę na terminal. Tego polecenia nie pytam drugi raz."

const val READ_TITLE: String = "Odczyt w tej rozmowie"

const val READ_ALREADY: String = "Ta rozmowa ma już jedno zatwierdzenie odczytu."

const val READ_ASK: String = "Odczyt czeka na zatwierdzenie: $APPROVALS_PAGE_URL"
