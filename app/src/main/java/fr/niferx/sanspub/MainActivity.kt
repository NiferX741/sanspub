package fr.niferx.sanspub

import android.Manifest
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import fr.niferx.sanspub.databinding.ActivityMainBinding
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val handler = Handler(Looper.getMainLooper())
    private var updating = false
    private var lastPrivateDns: String? = null
    private val tick = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 1000)
        }
    }

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { prepareVpn() }

    private val vpnConsent = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) startVpn()
        else Toast.makeText(this, R.string.vpn_refused, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupUpstream()
        binding.toggle.setOnClickListener { onToggle() }
        binding.btnBattery.setOnClickListener { SettingsIntents.openBattery(this) }
        binding.btnVpn.setOnClickListener { SettingsIntents.openVpn(this) }
        binding.btnPrivateDns.setOnClickListener { SettingsIntents.openPrivateDns(this) }
        binding.btnAutostart.setOnClickListener {
            if (!SettingsIntents.openAutostart(this)) {
                Toast.makeText(this, R.string.autostart_missing, Toast.LENGTH_LONG).show()
                SettingsIntents.openApp(this, packageName)
            }
        }
        binding.btnMsa.setOnClickListener {
            val pkg = SettingsIntents.installedMsa(this)
            if (pkg == null) Toast.makeText(this, R.string.msa_missing, Toast.LENGTH_LONG).show()
            else SettingsIntents.openApp(this, pkg)
        }
        binding.btnUpdate.setOnClickListener { updateList() }
        binding.domainInput.doAfterTextChanged { renderDomain(it?.toString().orEmpty()) }
        if (!EngineState.listReady) {
            Thread {
                runCatching { BlocklistRepository.apply(applicationContext) }
                runOnUiThread { render() }
            }.start()
        }
    }

    override fun onResume() {
        super.onResume()
        render()
        handler.postDelayed(tick, 1000)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    private fun setupUpstream() {
        val labels = Upstream.entries.map { it.label }
        val adapter = ArrayAdapter(this, R.layout.spinner_item, labels)
        adapter.setDropDownViewResource(R.layout.spinner_item)
        binding.upstream.adapter = adapter
        val saved = Upstream.fromPref(prefs().getString(Prefs.UPSTREAM, null))
        binding.upstream.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val choice = Upstream.entries[position]
                val current = prefs().getString(Prefs.UPSTREAM, Upstream.CLOUDFLARE.pref)
                if (choice.pref == current) return
                prefs().edit().putString(Prefs.UPSTREAM, choice.pref).apply()
                EngineState.upstreamLabel = choice.label
                if (EngineState.running) {
                    startService(Intent(this@MainActivity, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_RELOAD))
                }
                render()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        binding.upstream.setSelection(saved.ordinal)
    }

    private fun onToggle() {
        if (EngineState.running) {
            startService(Intent(this, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_STOP))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            prepareVpn()
        }
    }

    private fun prepareVpn() {
        val consent = VpnService.prepare(this)
        if (consent == null) startVpn() else vpnConsent.launch(consent)
    }

    private fun startVpn() {
        prefs().edit().putBoolean(Prefs.ENABLED, true).apply()
        ContextCompat.startForegroundService(
            this,
            Intent(this, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_START),
        )
    }

    private fun updateList() {
        if (updating) return
        updating = true
        binding.btnUpdate.isEnabled = false
        binding.updateStatus.setText(R.string.update_running)
        Thread {
            val message = BlocklistRepository.download(applicationContext)
            runOnUiThread {
                updating = false
                binding.btnUpdate.isEnabled = true
                binding.updateStatus.text = message
                render()
            }
        }.start()
    }

    private fun render() {
        val on = EngineState.running
        binding.statusTitle.setText(if (on) R.string.status_on else R.string.status_off)
        binding.statusTitle.setTextColor(getColor(if (on) R.color.ok else R.color.warn))
        binding.toggle.setText(if (on) R.string.action_off else R.string.action_on)
        val error = EngineState.lastError
        val detail = when {
            error != null -> error
            !EngineState.listReady -> getString(R.string.list_loading)
            on -> getString(R.string.status_detail_on, EngineState.upstreamLabel)
            else -> getString(R.string.status_detail_off)
        }
        binding.statusDetail.text = detail
        binding.statBlocked.text = grouped(EngineState.blocked.get())
        binding.statAllowed.text = grouped(EngineState.forwarded.get())
        binding.statDomains.text = grouped(EngineState.domains.toLong())
        val mode = privateDnsMode()
        val strict = mode == "hostname"
        binding.warningBanner.visibility = if (strict) View.VISIBLE else View.GONE
        if (on && mode != lastPrivateDns) {
            lastPrivateDns = mode
            startService(Intent(this, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_RELOAD))
        } else if (!on) {
            lastPrivateDns = mode
        }
        val msa = SettingsIntents.installedMsa(this)
        binding.btnMsa.visibility = if (msa == null) View.GONE else View.VISIBLE
        val power = getSystemService(PowerManager::class.java)
        val ignored = power.isIgnoringBatteryOptimizations(packageName)
        binding.btnBattery.setText(if (ignored) R.string.battery_ok else R.string.battery_ask)
        renderDomain(binding.domainInput.text?.toString().orEmpty())
    }

    private fun renderDomain(raw: String) {
        val name = raw.trim()
        if (name.isEmpty()) {
            binding.domainResult.text = ""
            return
        }
        if (Domains.normalize(name) == null) {
            binding.domainResult.setText(R.string.domain_invalid)
            binding.domainResult.setTextColor(getColor(R.color.warn))
            return
        }
        if (!EngineState.listReady) {
            binding.domainResult.setText(R.string.list_loading)
            binding.domainResult.setTextColor(getColor(R.color.muted))
            return
        }
        if (EngineState.filter.isBlocked(name)) {
            binding.domainResult.setText(R.string.domain_blocked)
            binding.domainResult.setTextColor(getColor(R.color.ok))
        } else {
            binding.domainResult.setText(R.string.domain_allowed)
            binding.domainResult.setTextColor(getColor(R.color.muted))
        }
    }

    private fun privateDnsMode(): String? =
        try {
            Settings.Global.getString(contentResolver, "private_dns_mode")
        } catch (_: Exception) {
            null
        }

    private fun grouped(value: Long): String = String.format(Locale.FRANCE, "%,d", value)

    private fun prefs() = getSharedPreferences(Prefs.FILE, MODE_PRIVATE)
}
