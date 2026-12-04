package app.aaps.pump.medtronic.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.ui.activities.TranslatedDaggerAppCompatActivity
import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import app.aaps.pump.common.events.EventRileyLinkDeviceStatusChange
import app.aaps.pump.medtronic.R
import app.aaps.pump.medtronic.MedtronicPumpPlugin
import app.aaps.pump.medtronic.data.MedtronicHistoryData
import app.aaps.pump.medtronic.events.EventMedtronicPumpHistoryChanged
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.kotlin.plusAssign
import java.util.Locale
import javax.inject.Inject

class MedtronicHistoryActivity : TranslatedDaggerAppCompatActivity() {

    @Inject lateinit var medtronicHistoryData: MedtronicHistoryData
    @Inject lateinit var historyDisplayCache: MedtronicHistoryDisplayCache
    @Inject lateinit var rh: ResourceHelper
    @Inject lateinit var rxBus: RxBus
    @Inject lateinit var aapsSchedulers: AapsSchedulers
    @Inject lateinit var fabricPrivacy: FabricPrivacy
    @Inject lateinit var medtronicPumpPlugin: MedtronicPumpPlugin
    @Inject lateinit var historyStatusFormatter: MedtronicHistoryStatusFormatter

    lateinit var historyTypeSpinner: Spinner
    lateinit var statusView: TextView
    lateinit var recyclerView: RecyclerView
    lateinit var llm: LinearLayoutManager
    lateinit var recyclerViewAdapter: RecyclerViewAdapter

    var filteredHistoryList: MutableList<MedtronicHistoryDisplayItem> = ArrayList()
    var manualChange = false
    lateinit var typeListFull: List<TypeList>
    private var disposable = CompositeDisposable()

    //private var _binding: MedtronicHistoryActivityBinding? = null

    //@Inject
    //var fragmentInjector: DispatchingAndroidInjector<Fragment>? = null

    // This property is only valid between onCreateView and
    // onDestroyView.
    //private val binding get() = _binding!!

    private fun filterHistory(group: PumpHistoryEntryGroup) {
        filteredHistoryList.clear()
        val list = historyDisplayCache.snapshot()

        //LOG.debug("Items on full list: {}", list.size());
        if (group === PumpHistoryEntryGroup.All) {
            filteredHistoryList.addAll(list)
        } else {
            for (pumpHistoryEntry in list) {
                if (pumpHistoryEntry.group === group) {
                    filteredHistoryList.add(pumpHistoryEntry)
                }
            }
        }

        recyclerViewAdapter.setHistoryListInternal(filteredHistoryList)
        recyclerViewAdapter.notifyDataSetChanged()
        updateStatus(list.isEmpty())
    }

    private fun updateStatus(allHistoryEmpty: Boolean) {
        val status = when {
            medtronicHistoryData.historyReadInProgress -> historyStatusFormatter.progress()

            medtronicHistoryData.lastHistoryReadSucceeded == false && allHistoryEmpty ->
                rh.gs(R.string.medtronic_history_status_read_failed)

            medtronicHistoryData.lastHistoryReadSucceeded == false ->
                rh.gs(R.string.medtronic_history_status_read_failed_cached)

            allHistoryEmpty ->
                rh.gs(R.string.medtronic_history_status_no_cache)

            filteredHistoryList.isEmpty() ->
                rh.gs(R.string.medtronic_history_status_no_records_for_filter)

            else -> null
        }
        statusView.visibility = View.VISIBLE
        statusView.text = listOfNotNull(status, historyStatusFormatter.details(medtronicPumpPlugin.nextHistoryReadAt)).joinToString("\n")
    }

    override fun onResume() {
        super.onResume()
        filterHistory(selectedGroup)
        setHistoryTypeSpinner()
        disposable += rxBus
            .toObservable(EventMedtronicPumpHistoryChanged::class.java)
            .observeOn(aapsSchedulers.main)
            .subscribe({ filterHistory(selectedGroup) }, fabricPrivacy::logException)
        disposable += rxBus
            .toObservable(EventRileyLinkDeviceStatusChange::class.java)
            .observeOn(aapsSchedulers.main)
            .subscribe({ updateStatus(historyDisplayCache.isEmpty()) }, fabricPrivacy::logException)
    }

    override fun onPause() {
        disposable.clear()
        super.onPause()
    }

    private fun setHistoryTypeSpinner() {
        manualChange = true
        for (i in typeListFull.indices) {
            if (typeListFull[i].entryGroup === selectedGroup) {
                historyTypeSpinner.setSelection(i)
                break
            }
        }
        manualChange = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.medtronic_history_activity)
        title = rh.gs(R.string.medtronic_pump_history)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)
        historyTypeSpinner = findViewById(R.id.medtronic_historytype)
        statusView = findViewById(R.id.medtronic_historystatus)
        recyclerView = findViewById(R.id.medtronic_history_recyclerview)
        recyclerView.setHasFixedSize(true)
        llm = LinearLayoutManager(this)
        recyclerView.layoutManager = llm
        recyclerViewAdapter = RecyclerViewAdapter(filteredHistoryList, resources.configuration.locales[0].language == Locale.CHINESE.language, rh)
        recyclerView.adapter = recyclerViewAdapter
        typeListFull = getTypeList(PumpHistoryEntryGroup.getTranslatedList(rh))
        val spinnerAdapter = ArrayAdapter(this, app.aaps.core.ui.R.layout.spinner_centered, typeListFull)
        historyTypeSpinner.adapter = spinnerAdapter
        historyTypeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (manualChange) return
                val selected = historyTypeSpinner.selectedItem as TypeList
                showingType = selected
                selectedGroup = selected.entryGroup
                filterHistory(selectedGroup)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
                if (manualChange) return
                filterHistory(PumpHistoryEntryGroup.All)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        recyclerView.adapter = null
        historyTypeSpinner.adapter = null
        historyTypeSpinner.onItemSelectedListener = null
    }

    private fun getTypeList(list: List<PumpHistoryEntryGroup>): List<TypeList> {
        val typeList = ArrayList<TypeList>()
        for (pumpHistoryEntryGroup in list) {
            typeList.add(TypeList(pumpHistoryEntryGroup))
        }
        return typeList
    }

    class TypeList internal constructor(var entryGroup: PumpHistoryEntryGroup) {

        var name: String = entryGroup.translated!!
        override fun toString(): String {
            return name
        }
    }

    class RecyclerViewAdapter internal constructor(
        var historyList: List<MedtronicHistoryDisplayItem>,
        private val useChineseLabels: Boolean,
        private val rh: ResourceHelper
    ) : RecyclerView.Adapter<RecyclerViewAdapter.HistoryViewHolder>() {

        fun setHistoryListInternal(historyList: List<MedtronicHistoryDisplayItem>) {
            // this.historyList.clear();
            // this.historyList.addAll(historyList);
            this.historyList = historyList

            // this.notifyDataSetChanged();
        }

        override fun onCreateViewHolder(viewGroup: ViewGroup, viewType: Int): HistoryViewHolder {
            val v = LayoutInflater.from(viewGroup.context).inflate(
                R.layout.medtronic_history_item,  //
                viewGroup, false
            )
            return HistoryViewHolder(v)
        }

        override fun onBindViewHolder(holder: HistoryViewHolder, position: Int) {
            val record = historyList[position]
            holder.timeView.text = if (useChineseLabels && record.dateTimeString == "Unknown") "时间未知" else record.dateTimeString
            if (record.isLocalTbrCommand) {
                holder.typeView.text = when (record.localTbrOperation) {
                    MedtronicLocalTbrOperation.CANCEL.name -> rh.gs(R.string.medtronic_history_local_tbr_cancel)
                    else                                   -> rh.gs(R.string.medtronic_history_local_tbr_set)
                }
                holder.valueView.text = localTbrDescription(record)
            } else {
                holder.typeView.text = if (useChineseLabels) MedtronicHistoryChineseFormatter.typeName(record.entryType) else record.entryType.description
                holder.valueView.text = if (useChineseLabels) record.chineseValue else record.displayableValue
            }
        }

        private fun localTbrDescription(record: MedtronicHistoryDisplayItem): String {
            val result = when (record.localTbrOutcome) {
                MedtronicLocalTbrOutcome.NOT_SENT.name          -> rh.gs(R.string.medtronic_history_local_tbr_not_sent)
                MedtronicLocalTbrOutcome.STATE_UNKNOWN.name     -> rh.gs(R.string.medtronic_history_local_tbr_unknown)
                MedtronicLocalTbrOutcome.VERIFIED.name          -> rh.gs(R.string.medtronic_history_local_tbr_verified)
                MedtronicLocalTbrOutcome.ALREADY_SATISFIED.name -> rh.gs(R.string.medtronic_history_local_tbr_already_satisfied)
                else                                             -> rh.gs(R.string.medtronic_history_local_tbr_unknown)
            }
            return if (record.localTbrOperation == MedtronicLocalTbrOperation.SET.name &&
                record.requestedRate != null && record.requestedDurationMinutes != null
            ) rh.gs(R.string.medtronic_history_local_tbr_set_value, record.requestedRate, record.requestedDurationMinutes, result)
            else result
        }

        override fun getItemCount(): Int {
            return historyList.size
        }

        class HistoryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {

            // cv = (CardView)itemView.findViewById(R.id.rileylink_history_item);
            var timeView: TextView = itemView.findViewById(R.id.medtronic_history_time)
            var typeView: TextView = itemView.findViewById(R.id.medtronic_history_source)
            var valueView: TextView = itemView.findViewById(R.id.medtronic_history_description)
        }

    }

    companion object {

        var showingType: TypeList? = null
        var selectedGroup = PumpHistoryEntryGroup.All
    }
}
