package aiagent.agent.approval

/**
 * Jedno żądanie użytkownika dostaje jedną zgodę na internet i jedną na terminal.
 * Kolejna strona albo kolejne polecenie bez zmiany komputera czeka w kolejce tej zgody.
 * Ten sam krok drugi raz zatrzymuje się.
 */
class RequestPermit {
    private val gate = Any()
    private val seen = HashSet<String>()
    private val internetByRequest = HashMap<String, String>()
    private val terminalByRequest = HashMap<String, String>()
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
        }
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
