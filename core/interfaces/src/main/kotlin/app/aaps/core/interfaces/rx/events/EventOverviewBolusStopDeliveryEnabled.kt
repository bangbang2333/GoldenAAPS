package app.aaps.core.interfaces.rx.events

class EventOverviewBolusStopDeliveryEnabled(
    var isEnabled: Boolean,
    var isVisible: Boolean = true,
    var buttonText: String? = null
) : Event()
