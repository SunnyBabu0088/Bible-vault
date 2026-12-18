package com.biblevault.app.feature.events

import com.biblevault.app.feature.events.data.SeasonalEventRegistry
import com.biblevault.app.feature.events.model.SeasonalEvent
import com.biblevault.app.feature.events.model.SeasonalEventType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Singleton manager governing active seasonal events across BibleNova AI.
 * Enables switching active events dynamically or substituting Christmas with New Year, Easter, etc.
 */
object SeasonalEventManager {

    // Default active event is CHRISTMAS_EVENT
    private val _activeEvent = MutableStateFlow<SeasonalEvent?>(SeasonalEventRegistry.CHRISTMAS_EVENT)
    val activeEvent: StateFlow<SeasonalEvent?> = _activeEvent.asStateFlow()

    private val _isCinematicActive = MutableStateFlow(false)
    val isCinematicActive: StateFlow<Boolean> = _isCinematicActive.asStateFlow()

    fun setCinematicActive(active: Boolean) {
        _isCinematicActive.value = active
    }

    /**
     * Set a custom or pre-configured seasonal event.
     */
    fun setActiveEvent(event: SeasonalEvent?) {
        _activeEvent.value = event
    }

    /**
     * Switch to a pre-configured event type cleanly with a single call.
     */
    fun setEventType(type: SeasonalEventType) {
        _activeEvent.value = when (type) {
            SeasonalEventType.CHRISTMAS -> SeasonalEventRegistry.CHRISTMAS_EVENT
            SeasonalEventType.NEW_YEAR -> SeasonalEventRegistry.NEW_YEAR_EVENT
            SeasonalEventType.EASTER -> SeasonalEventRegistry.EASTER_EVENT
            SeasonalEventType.THANKSGIVING -> SeasonalEventRegistry.THANKSGIVING_EVENT
            SeasonalEventType.GENERAL -> null
        }
    }

    /**
     * Hide or disable seasonal events.
     */
    fun disableEvents() {
        _activeEvent.value = null
    }

    /**
     * Whether any seasonal event is currently active.
     */
    fun isEventActive(): Boolean = _activeEvent.value != null
}
