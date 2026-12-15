package aiagent.app

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ThreadContextElement

/**
 * Rozmowa bieżącego żądania. Element wraca na wątek po każdym zawieszeniu,
 * więc zapis zatwierdzenia widzi to samo id.
 */
class BoundConversation(
    val id: String,
) : ThreadContextElement<String?>, AbstractCoroutineContextElement(Key) {
    override fun updateThreadContext(context: CoroutineContext): String? {
        val previous = current.get()
        current.set(id)
        return previous
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: String?) {
        if (oldState == null) current.remove() else current.set(oldState)
    }

    companion object Key : CoroutineContext.Key<BoundConversation> {
        private val current = ThreadLocal<String?>()

        fun id(): String? = current.get()
    }
}
