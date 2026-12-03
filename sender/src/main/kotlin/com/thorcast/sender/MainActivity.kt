package com.thorcast.sender

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.thorcast.protocol.Resolution
import com.thorcast.protocol.SenderState
import com.thorcast.protocol.StopReason
import com.thorcast.protocol.StreamSettings
import com.thorcast.protocol.parseEndpoint

class MainActivity : AppCompatActivity() {

    private lateinit var discovery: TvDiscovery
    private lateinit var adapter: ArrayAdapter<String>
    private lateinit var resolutionGroup: RadioGroup
    private lateinit var bitrateSeek: SeekBar
    private lateinit var bitrateLabel: TextView
    private lateinit var audioSwitch: SwitchCompat
    private lateinit var listPanel: View
    private lateinit var castPanel: View
    private lateinit var statusMessage: TextView
    private lateinit var emptyText: TextView
    private lateinit var castName: TextView
    private lateinit var castRtt: TextView

    private var tvs: List<Tv> = emptyList()
    private var pending: Tv? = null
    private var loading = false

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            render()
        }
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { requestCapture() }

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val target = pending
            val data = result.data
            pending = null
            if (target == null) return@registerForActivityResult
            if (result.resultCode != RESULT_OK || data == null) {
                Toast.makeText(this, R.string.capture_denied, Toast.LENGTH_LONG).show()
                return@registerForActivityResult
            }
            startForegroundService(
                Intent(this, CastService::class.java)
                    .setAction(CastService.ACTION_START)
                    .putExtra(CastService.EXTRA_RESULT_CODE, result.resultCode)
                    .putExtra(CastService.EXTRA_RESULT_DATA, data)
                    .putExtra(CastService.EXTRA_HOST, target.endpoint.host)
                    .putExtra(CastService.EXTRA_PORT, target.endpoint.port)
                    .putExtra(CastService.EXTRA_TV_NAME, target.name)
            )
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        resolutionGroup = findViewById(R.id.resolutionGroup)
        bitrateSeek = findViewById(R.id.bitrateSeek)
        bitrateLabel = findViewById(R.id.bitrateLabel)
        audioSwitch = findViewById(R.id.audioSwitch)
        listPanel = findViewById(R.id.listPanel)
        castPanel = findViewById(R.id.castPanel)
        statusMessage = findViewById(R.id.statusMessage)
        emptyText = findViewById(R.id.emptyText)
        castName = findViewById(R.id.castName)
        castRtt = findViewById(R.id.castRtt)

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        val list = findViewById<ListView>(R.id.tvList)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> tvs.getOrNull(position)?.let { startCast(it) } }
        findViewById<Button>(R.id.connectIpButton).setOnClickListener { showIpDialog() }
        findViewById<Button>(R.id.stopButton).setOnClickListener {
            startService(Intent(this, CastService::class.java).setAction(CastService.ACTION_STOP))
        }

        loadSettings()
        resolutionGroup.setOnCheckedChangeListener { _, _ -> saveSettings() }
        audioSwitch.setOnCheckedChangeListener { _, _ -> saveSettings() }
        bitrateSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                updateBitrateLabel()
                saveSettings()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })

        discovery = TvDiscovery(this) { found ->
            tvs = found
            adapter.clear()
            adapter.addAll(found.map { it.name })
            emptyText.visibility = if (found.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(
            stateReceiver,
            IntentFilter(CastService.ACTION_STATE),
            Context.RECEIVER_NOT_EXPORTED,
        )
        discovery.start()
        render()
    }

    override fun onStop() {
        unregisterReceiver(stateReceiver)
        discovery.stop()
        super.onStop()
    }

    private fun loadSettings() {
        val settings = SenderPrefs.load(this)
        loading = true
        resolutionGroup.check(if (settings.resolution == Resolution.P720) R.id.resolution720 else R.id.resolution1080)
        bitrateSeek.progress = settings.bitrateMbps - MIN_BITRATE
        audioSwitch.isChecked = settings.audioEnabled
        loading = false
        updateBitrateLabel()
    }

    private fun currentSettings(): StreamSettings = StreamSettings(
        resolution = if (resolutionGroup.checkedRadioButtonId == R.id.resolution720) Resolution.P720 else Resolution.P1080,
        bitrateMbps = bitrateSeek.progress + MIN_BITRATE,
        audioEnabled = audioSwitch.isChecked,
    )

    private fun saveSettings() {
        if (loading) return
        SenderPrefs.save(this, currentSettings())
    }

    private fun updateBitrateLabel() {
        bitrateLabel.text = getString(R.string.bitrate_label, bitrateSeek.progress + MIN_BITRATE)
    }

    private fun showIpDialog() {
        val input = EditText(this).apply { hint = getString(R.string.connect_by_ip_hint) }
        AlertDialog.Builder(this)
            .setTitle(R.string.connect_by_ip)
            .setView(input)
            .setPositiveButton(R.string.connect) { _, _ ->
                val endpoint = parseEndpoint(input.text.toString())
                if (endpoint == null) {
                    Toast.makeText(this, R.string.invalid_address, Toast.LENGTH_LONG).show()
                } else {
                    startCast(Tv(endpoint.host, endpoint))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun startCast(tv: Tv) {
        val state = CastService.status.state
        if (state is SenderState.Connecting || state is SenderState.Streaming) return
        saveSettings()
        pending = tv
        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }
        if (audioSwitch.isChecked && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.RECORD_AUDIO
        }
        if (missing.isEmpty()) requestCapture() else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun requestCapture() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        captureLauncher.launch(manager.createScreenCaptureIntent())
    }

    private fun render() {
        val status = CastService.status
        val active = status.state is SenderState.Connecting || status.state is SenderState.Streaming
        listPanel.visibility = if (active) View.GONE else View.VISIBLE
        castPanel.visibility = if (active) View.VISIBLE else View.GONE
        when (val state = status.state) {
            is SenderState.Connecting -> {
                castName.text = getString(R.string.connecting_to, status.tvName)
                castRtt.text = ""
            }
            is SenderState.Streaming -> {
                castName.text = getString(R.string.casting_to, status.tvName)
                castRtt.text = getString(R.string.rtt_label, state.rttMs)
            }
            else -> Unit
        }
        val stopped = status.state as? SenderState.Stopped
        if (stopped == null || stopped.reason == StopReason.USER || active) {
            statusMessage.visibility = View.GONE
        } else {
            val base = getString(reasonText(stopped.reason))
            statusMessage.text = if (status.message.isEmpty()) base else getString(R.string.stopped_detail, base, status.message)
            statusMessage.visibility = View.VISIBLE
        }
    }

    private fun reasonText(reason: StopReason): Int = when (reason) {
        StopReason.USER -> R.string.stopped_user
        StopReason.REJECTED_BUSY -> R.string.stopped_busy
        StopReason.REJECTED_VERSION -> R.string.stopped_version
        StopReason.CONNECTION_LOST -> R.string.stopped_lost
        StopReason.CAPTURE_STOPPED -> R.string.stopped_capture
        StopReason.CODEC_ERROR -> R.string.stopped_codec
        StopReason.PERMISSION_DENIED -> R.string.stopped_permission
    }

    private companion object {
        const val MIN_BITRATE = 4
    }
}
