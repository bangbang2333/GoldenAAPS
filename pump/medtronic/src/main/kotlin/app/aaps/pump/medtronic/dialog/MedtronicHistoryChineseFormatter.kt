package app.aaps.pump.medtronic.dialog

import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntryType
import app.aaps.pump.medtronic.data.dto.BolusDTO
import app.aaps.pump.medtronic.data.dto.BolusWizardDTO
import app.aaps.pump.medtronic.data.dto.DailyTotalsDTO
import app.aaps.pump.medtronic.data.dto.TempBasalPair
import app.aaps.pump.medtronic.defs.PumpBolusType
import java.util.Locale

/** Chinese presentation only. Protocol names and decoded data stay unchanged. */
internal object MedtronicHistoryChineseFormatter {

    fun typeName(type: PumpHistoryEntryType): String = when (type) {
        PumpHistoryEntryType.None                                 -> "无"
        PumpHistoryEntryType.Bolus                                -> "大剂量"
        PumpHistoryEntryType.Prime                                -> "充盈"
        PumpHistoryEntryType.NoDeliveryAlarm                      -> "无输注报警"
        PumpHistoryEntryType.EndResultTotals                      -> "结果汇总"
        PumpHistoryEntryType.ChangeBasalProfile_OldProfile        -> "更改基础率方案（旧方案）"
        PumpHistoryEntryType.ChangeBasalProfile_NewProfile        -> "更改基础率方案（新方案）"
        PumpHistoryEntryType.CalBGForPH                           -> "记录校准血糖"
        PumpHistoryEntryType.SensorAlert                          -> "传感器报警"
        PumpHistoryEntryType.ClearAlarm                           -> "清除报警"
        PumpHistoryEntryType.ChangeBasalPattern                   -> "更改基础率模式"
        PumpHistoryEntryType.TempBasalDuration                    -> "临时基础率时长"
        PumpHistoryEntryType.ChangeTime                           -> "更改时间"
        PumpHistoryEntryType.NewTimeSet                           -> "设置新时间"
        PumpHistoryEntryType.LowBattery                           -> "电池电量低"
        PumpHistoryEntryType.BatteryChange                        -> "更换电池"
        PumpHistoryEntryType.SetAutoOff                           -> "设置自动关机"
        PumpHistoryEntryType.SuspendPump                          -> "暂停泵"
        PumpHistoryEntryType.ResumePump                           -> "恢复泵"
        PumpHistoryEntryType.SelfTest                             -> "自检"
        PumpHistoryEntryType.Rewind                               -> "回卷"
        PumpHistoryEntryType.ClearSettings                        -> "清除设置"
        PumpHistoryEntryType.ChangeChildBlockEnable               -> "更改儿童锁"
        PumpHistoryEntryType.ChangeMaxBolus                       -> "更改最大大剂量"
        PumpHistoryEntryType.EnableDisableRemote                  -> "启用或禁用遥控"
        PumpHistoryEntryType.ChangeRemoteId                       -> "更改遥控器编号"
        PumpHistoryEntryType.ChangeMaxBasal                       -> "更改最大基础率"
        PumpHistoryEntryType.BolusWizardEnabled                   -> "启用大剂量向导"
        PumpHistoryEntryType.EventUnknown_MM512_0x2e              -> "未知事件 0x2E"
        PumpHistoryEntryType.BolusWizard512                       -> "大剂量向导（512）"
        PumpHistoryEntryType.UnabsorbedInsulin512                 -> "未吸收胰岛素（512）"
        PumpHistoryEntryType.ChangeBGReminderOffset               -> "更改血糖提醒提前量"
        PumpHistoryEntryType.ChangeAlarmClockTime                 -> "更改闹钟时间"
        PumpHistoryEntryType.TempBasalRate                        -> "临时基础率速率"
        PumpHistoryEntryType.LowReservoir                         -> "储药器余量低"
        PumpHistoryEntryType.ChangeAlarmClock                     -> "更改闹钟"
        PumpHistoryEntryType.ChangeMeterId                        -> "更改血糖仪编号"
        PumpHistoryEntryType.BGReceived512                        -> "收到血糖值（512）"
        PumpHistoryEntryType.ConfirmInsulinChange                 -> "确认更换胰岛素"
        PumpHistoryEntryType.SensorStatus                         -> "传感器状态"
        PumpHistoryEntryType.ChangeParadigmID                     -> "更改泵系列标识"
        PumpHistoryEntryType.BGReceived                           -> "收到血糖值"
        PumpHistoryEntryType.JournalEntryMealMarker               -> "进餐标记"
        PumpHistoryEntryType.JournalEntryExerciseMarker           -> "运动标记"
        PumpHistoryEntryType.JournalEntryInsulinMarker            -> "胰岛素标记"
        PumpHistoryEntryType.JournalEntryOtherMarker              -> "其他标记"
        PumpHistoryEntryType.EnableSensorAutoCal                  -> "启用传感器自动校准"
        PumpHistoryEntryType.BolusWizardSetup512                  -> "大剂量向导设置（512）"
        PumpHistoryEntryType.ChangeSensorSetup2                   -> "更改传感器设置 2"
        PumpHistoryEntryType.Sensor_0x51                          -> "未知传感器事件 0x51"
        PumpHistoryEntryType.Sensor_0x52                          -> "未知传感器事件 0x52"
        PumpHistoryEntryType.ChangeSensorAlarmSilenceConfig       -> "更改传感器报警静音设置"
        PumpHistoryEntryType.Sensor_0x54                          -> "未知传感器事件 0x54"
        PumpHistoryEntryType.Sensor_0x55                          -> "未知传感器事件 0x55"
        PumpHistoryEntryType.ChangeSensorRateOfChangeAlertSetup   -> "更改传感器变化率报警"
        PumpHistoryEntryType.ChangeBolusScrollStepSize            -> "更改大剂量调节步长"
        PumpHistoryEntryType.BolusWizardSetup                     -> "大剂量向导设置（522）"
        PumpHistoryEntryType.BolusWizard                          -> "大剂量向导估算"
        PumpHistoryEntryType.UnabsorbedInsulin                    -> "未吸收胰岛素"
        PumpHistoryEntryType.SaveSettings                         -> "保存设置"
        PumpHistoryEntryType.ChangeVariableBolus                  -> "更改组合大剂量"
        PumpHistoryEntryType.ChangeAudioBolus                     -> "更改快捷大剂量"
        PumpHistoryEntryType.ChangeBGReminderEnable               -> "更改血糖提醒"
        PumpHistoryEntryType.ChangeAlarmClockEnable               -> "更改闹钟启用状态"
        PumpHistoryEntryType.ChangeTempBasalType                  -> "更改临时基础率类型"
        PumpHistoryEntryType.ChangeAlarmNotifyMode                -> "更改报警通知模式"
        PumpHistoryEntryType.ChangeTimeFormat                     -> "更改时间格式"
        PumpHistoryEntryType.ChangeReservoirWarningTime           -> "更改储药器预警时间"
        PumpHistoryEntryType.ChangeBolusReminderEnable            -> "更改大剂量提醒"
        PumpHistoryEntryType.SetBolusReminderTime                 -> "设置大剂量提醒时间"
        PumpHistoryEntryType.DeleteBolusReminderTime              -> "删除大剂量提醒时间"
        PumpHistoryEntryType.BolusReminder                        -> "大剂量提醒"
        PumpHistoryEntryType.DeleteAlarmClockTime                 -> "删除闹钟时间"
        PumpHistoryEntryType.DailyTotals515                       -> "每日汇总（515）"
        PumpHistoryEntryType.DailyTotals522                       -> "每日汇总（522）"
        PumpHistoryEntryType.DailyTotals523                       -> "每日汇总（523）"
        PumpHistoryEntryType.ChangeCarbUnits                      -> "更改碳水单位"
        PumpHistoryEntryType.BasalProfileStart                    -> "基础率方案开始"
        PumpHistoryEntryType.ChangeWatchdogEnable                 -> "更改通信监控"
        PumpHistoryEntryType.ChangeOtherDeviceID                  -> "更改其他设备编号"
        PumpHistoryEntryType.ChangeWatchdogMarriageProfile        -> "更改通信配对方案"
        PumpHistoryEntryType.DeleteOtherDeviceID                  -> "删除其他设备编号"
        PumpHistoryEntryType.ChangeCaptureEventEnable             -> "更改事件记录开关"
        PumpHistoryEntryType.IanA8                                -> "未知事件 0xA8"
        PumpHistoryEntryType.ReadOtherDevicesIDs                  -> "读取其他设备编号"
        PumpHistoryEntryType.ReadCaptureEventEnabled              -> "读取事件记录状态"
        PumpHistoryEntryType.ChangeCaptureEventEnable2            -> "更改事件记录开关 2"
        PumpHistoryEntryType.ReadOtherDevicesStatus               -> "读取其他设备状态"
        PumpHistoryEntryType.TempBasalCombined                    -> "临时基础率"
        PumpHistoryEntryType.UnknownBasePacket                    -> "未知基础数据包"
    }

    fun value(entry: PumpHistoryEntry): String {
        return when (val value = entry.getDecodedDataEntry("Object")) {
            is TempBasalPair -> formatTempBasal(value)
            is BolusDTO      -> formatBolus(value)
            is BolusWizardDTO -> formatBolusWizard(value)
            is DailyTotalsDTO -> formatDailyTotals(value)
            else             -> formatEntrySpecificValue(entry)
        }
    }

    private fun formatTempBasal(value: TempBasalPair): String = when {
        value.isCancelTBR -> "取消临时基础率"
        value.isPercent   -> String.format(Locale.CHINA, "速率：%.0f%%，时长：%d 分钟", value.insulinRate, value.durationMinutes)
        else              -> String.format(Locale.CHINA, "速率：%.3f U/h，时长：%d 分钟", value.insulinRate, value.durationMinutes)
    }

    private fun formatBolus(value: BolusDTO): String = when (value.bolusType) {
        PumpBolusType.Extended -> String.format(Locale.CHINA, "方波大剂量：%.2f U，时长：%s", value.deliveredAmount, duration(value.duration))
        PumpBolusType.Multiwave -> String.format(
            Locale.CHINA,
            "双波大剂量：立即 %.2f U，延长 %.2f U，时长：%s",
            value.immediateAmount ?: 0.0,
            value.deliveredAmount,
            duration(value.duration)
        )

        PumpBolusType.Audio -> String.format(Locale.CHINA, "快捷大剂量：%.2f U", value.deliveredAmount)
        else                -> String.format(Locale.CHINA, "%.2f U", value.deliveredAmount)
    }

    private fun formatBolusWizard(value: BolusWizardDTO): String = String.format(
        Locale.CHINA,
        "血糖：%d mg/dL，碳水：%d %s，碳水系数：%.3f，敏感系数：%.3f，目标血糖：%d–%d mg/dL，建议总量：%.3f U，校正：%.3f U，进餐：%.3f U，未吸收胰岛素：%.3f U",
        value.bloodGlucose,
        value.carbs,
        value.chUnit,
        value.carbRatio,
        value.insulinSensitivity,
        value.bgTargetLow,
        value.bgTargetHigh,
        value.bolusTotal,
        value.correctionEstimate,
        value.foodEstimate,
        value.unabsorbedInsulin
    )

    private fun formatDailyTotals(value: DailyTotalsDTO): String =
        if (value.insulinBasal == 0.0) String.format(Locale.CHINA, "总胰岛素：%.2f U", value.insulinTotal)
        else String.format(Locale.CHINA, "基础胰岛素：%.2f U，总胰岛素：%.2f U", value.insulinBasal, value.insulinTotal)

    private fun formatEntrySpecificValue(entry: PumpHistoryEntry): String = when (entry.entryType) {
        PumpHistoryEntryType.BatteryChange -> if (entry.getDecodedDataEntry("isRemoved") == true) "电池已取出" else "电池已装入"
        PumpHistoryEntryType.Prime -> String.format(
            Locale.CHINA,
            "充盈量：%.2f U，设定量：%.2f U",
            (entry.getDecodedDataEntry("Amount") as? Number)?.toDouble() ?: 0.0,
            (entry.getDecodedDataEntry("FixedAmount") as? Number)?.toDouble() ?: 0.0
        )

        PumpHistoryEntryType.BGReceived,
        PumpHistoryEntryType.BGReceived512 -> "血糖：${entry.getDecodedDataEntry("GlucoseMgdl") ?: "--"} mg/dL，血糖仪编号：${entry.getDecodedDataEntry("MeterSerial") ?: "--"}"

        PumpHistoryEntryType.LowReservoir -> entry.displayableValue.takeIf { it.isNotBlank() }?.let { "剩余：$it U" } ?: ""
        PumpHistoryEntryType.BasalProfileStart -> entry.displayableValue.takeIf { it.isNotBlank() }?.let { "基础率：$it U/h" } ?: ""
        else -> translateKnownText(entry.displayableValue)
    }

    private fun translateKnownText(value: String): String = value
        .replace("Battery Removed", "电池已取出")
        .replace("Battery Replaced", "电池已装入")
        .replace("Cancel TBR", "取消临时基础率")
        .replace("Basal Insulin:", "基础胰岛素：")
        .replace("Total Insulin:", "总胰岛素：")
        .replace("Fixed Amount=", "设定量：")
        .replace("Amount=", "剂量：")
        .replace("Meter Serial:", "血糖仪编号：")
        .replace("Glucose:", "血糖：")
        .replace("Duration:", "时长：")
        .replace("Rate:", "速率：")
        .replace(" min", " 分钟")
        .replace("No data", "无详情")
        .replace("Unknown", "未知")

    private fun duration(minutes: Int): String {
        val hours = minutes / 60
        val remainingMinutes = minutes % 60
        return when {
            hours == 0            -> "$remainingMinutes 分钟"
            remainingMinutes == 0 -> "$hours 小时"
            else                  -> "$hours 小时 $remainingMinutes 分钟"
        }
    }
}
