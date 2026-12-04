package app.aaps.pump.common.events

import app.aaps.core.interfaces.rx.events.Event

class EventRileyLinkBatteryLevelChanged(val batteryLevel: Int?) : Event()
