package app.aaps.pump.medtronic.data.dto

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.common.hw.rileylink.data.RLHistoryItem
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkTargetDevice
import app.aaps.pump.medtronic.R
import app.aaps.pump.medtronic.defs.MedtronicCommandType
import org.joda.time.LocalDateTime

class RLHistoryItemMedtronic(private val medtronicCommandType: MedtronicCommandType) :
    RLHistoryItem(LocalDateTime(), RLHistoryItemSource.MedtronicCommand, RileyLinkTargetDevice.MedtronicPump) {

    override fun getDescription(rh: ResourceHelper): String =
        if (RLHistoryItemSource.MedtronicCommand != source) super.getDescription(rh)
        else if (medtronicCommandType == MedtronicCommandType.GetHistoryData) rh.gs(R.string.medtronic_cmd_desc_get_history_event)
        else medtronicCommandType.resourceId?.let { rh.gs(it) } ?: rh.gs(R.string.medtronic_cmd_desc_unknown_event)
}
