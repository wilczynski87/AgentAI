package aiagent.app

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ThreadContextElement

/**
 * Rozmowa bieżącego żądania. Element wraca na wątek po każdym zawieszeniu,
 * więc zapis zatwierdzenia widzi to samo id.
 */
internal class BoundConversation(
    val id: String,
    val task: String,
) : ThreadContextElement<BoundWork?>, AbstractCoroutineContextElement(Key) {
    override fun updateThreadContext(context: CoroutineContext): BoundWork? {
        val previous = current.get()
        current.set(BoundWork(id, task))
        return previous
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: BoundWork?) {
        if (oldState == null) current.remove() else current.set(oldState)
    }

    companion object Key : CoroutineContext.Key<BoundConversation> {
        private val current = ThreadLocal<BoundWork?>()

        fun id(): String? = current.get()?.id

        fun task(): String? = current.get()?.task?.trim()?.ifEmpty { null }
    }
}

internal data class BoundWork(val id: String, val task: String)
