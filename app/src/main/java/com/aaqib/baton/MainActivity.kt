package com.aaqib.baton

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity() {

    private lateinit var sessionMeta: TextView
    private lateinit var statusDot: View
    private lateinit var statusWord: TextView
    private lateinit var statusChip: LinearLayout

    private lateinit var segAuto: TextView
    private lateinit var segManual: TextView
    private var relayModeAuto = true

    private lateinit var bridgeState: TextView
    private lateinit var bridgeHeadline: TextView
    private lateinit var nameA: TextView
    private lateinit var nameB: TextView
    private lateinit var btnAuto: TextView
    private lateinit var autoActionsRow: LinearLayout
    private lateinit var manualActionsRow: LinearLayout
    private lateinit var btnManualAB: TextView
    private lateinit var btnManualBA: TextView

    private lateinit var accessValue: TextView
    private lateinit var batteryValue: TextView
    private lateinit var maxTurnsValue: TextView
    private lateinit var bubbleSwitch: AppleSwitchView

    private lateinit var viewRelay: LinearLayout
    private lateinit var viewActivity: LinearLayout
    private lateinit var tabRelay: LinearLayout
    private lateinit var tabActivity: LinearLayout
    private lateinit var tabRelayIcon: TabIconView
    private lateinit var tabRelayLabel: TextView
    private lateinit var tabActivityIcon: TabIconView
    private lateinit var tabActivityLabel: TextView

    private lateinit var logText: TextView

    private val storeListener: () -> Unit = { runOnUiThread { refreshUi() } }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.parseColor("#000000")
        window.navigationBarColor = Color.parseColor("#000000")
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        AppProfiles.load(applicationContext)
        BatonNotifier.ensureChannels(applicationContext)
        RelayStore.loadState(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !BatonNotifier.hasNotificationPermission(applicationContext)
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }

        val outer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#000000"))
        }

        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Sticky Top Toolbar
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setBackgroundColor(Color.parseColor("#E6141416"))
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        sessionMeta = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#99EBEBF5"))
        }
        val btnReset = TextView(this).apply {
            text = "Reset"
            textSize = 15f
            setTextColor(Color.parseColor("#FFB340"))
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            setPadding(dp(8), 0, 0, 0)
            setOnClickListener {
                RelayStore.clearLogs(applicationContext)
                Toast.makeText(this@MainActivity, "Session reset", Toast.LENGTH_SHORT).show()
            }
        }
        toolbar.addView(sessionMeta, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        toolbar.addView(btnReset)

        val toolbarDivider = View(this).apply {
            setBackgroundColor(Color.parseColor("#99545458"))
        }

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(18), dp(12), dp(18), dp(104))
        }
        val scrollContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // ================= TAB 1: RELAY =================
        viewRelay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Large Title Row
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(16))
        }
        val brandGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val markBox = FrameLayout(this).apply {
            background = roundRect("#1C1C1E", 10)
            addView(BatonMarkView(this@MainActivity), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }
        val titleText = TextView(this).apply {
            text = "Baton"
            textSize = 34f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = -0.02f
            setTextColor(Color.parseColor("#FFFFFF"))
            setPadding(dp(12), 0, 0, 0)
        }
        brandGroup.addView(markBox, LinearLayout.LayoutParams(dp(38), dp(38)))
        brandGroup.addView(titleText)

        statusChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = roundRect("#2930D158", 999)
        }
        statusDot = View(this).apply {
            background = roundRect("#30D158", 999)
        }
        statusWord = TextView(this).apply {
            text = "Ready"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#30D158"))
            setPadding(dp(6), 0, 0, 0)
        }
        statusChip.addView(statusDot, LinearLayout.LayoutParams(dp(7), dp(7)))
        statusChip.addView(statusWord)

        titleRow.addView(brandGroup, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(statusChip)

        // Segmented Control (Auto / Manual)
        val segmentedTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
            background = roundRect("#3D767680", 9)
        }
        segAuto = TextView(this).apply {
            text = "Auto"
            textSize = 15f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFFFFF"))
            minimumHeight = dp(32)
            background = roundRect("#636366", 7)
            setOnClickListener { setRelayMode(true) }
        }
        segManual = TextView(this).apply {
            text = "Manual"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FFFFFF"))
            minimumHeight = dp(32)
            setOnClickListener { setRelayMode(false) }
        }
        segmentedTrack.addView(segAuto, LinearLayout.LayoutParams(0, dp(34), 1f))
        segmentedTrack.addView(segManual, LinearLayout.LayoutParams(0, dp(34), 1f))

        // Hero Bridge Card (#1C1C1E, 22dp radius, zero colored borders)
        val bridgeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = roundRect("#1C1C1E", 22)
        }
        bridgeState = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#99EBEBF5"))
        }
        bridgeHeadline = TextView(this).apply {
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFFFFF"))
            setPadding(0, dp(4), 0, dp(6))
        }
        val bridgeSub = TextView(this).apply {
            text = "Tap a peer below to switch apps, or start the loop."
            textSize = 15f
            setTextColor(Color.parseColor("#99EBEBF5"))
            setPadding(0, 0, 0, dp(14))
        }

        val peerGrid = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(14))
        }
        val peerA = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundRect("#3D787880", 14)
            setOnClickListener {
                val next = AppProfiles.cycleAppA(applicationContext)
                RelayStore.log("Selected App A = ${next.displayName}")
                refreshUi()
            }
        }
        peerA.addView(TextView(this).apply {
            text = "ARCHITECT"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.04f
            setTextColor(Color.parseColor("#99EBEBF5"))
        })
        nameA = TextView(this).apply {
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFFFFF"))
            setPadding(0, dp(3), 0, 0)
        }
        peerA.addView(nameA)

        val peerB = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundRect("#3D787880", 14)
            setOnClickListener {
                val next = AppProfiles.cycleAppB(applicationContext)
                RelayStore.log("Selected App B = ${next.displayName}")
                refreshUi()
            }
        }
        peerB.addView(TextView(this).apply {
            text = "BUILDER"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.04f
            setTextColor(Color.parseColor("#99EBEBF5"))
        })
        nameB = TextView(this).apply {
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFFFFF"))
            setPadding(0, dp(3), 0, 0)
        }
        peerB.addView(nameB)

        peerGrid.addView(peerA, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
        peerGrid.addView(peerB, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        autoActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        btnAuto = TextView(this).apply {
            text = "Start Auto"
            textSize = 17f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#000000"))
            minimumHeight = dp(46)
            background = roundRect("#F5A623", 14)
            setOnClickListener { onPrimaryAutoTap() }
        }
        val btnSwap = TextView(this).apply {
            text = "Swap"
            textSize = 17f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFB340"))
            minimumHeight = dp(46)
            background = roundRect("#3D787880", 14)
            setOnClickListener {
                AppProfiles.swap(applicationContext)
                RelayStore.log("Swapped peers: ${AppProfiles.getAppA().displayName} ↔ ${AppProfiles.getAppB().displayName}")
                refreshUi()
                Toast.makeText(this@MainActivity, "Swapped Architect & Builder", Toast.LENGTH_SHORT).show()
            }
        }
        autoActionsRow.addView(btnAuto, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(10) })
        autoActionsRow.addView(btnSwap, LinearLayout.LayoutParams(0, dp(46), 1f))

        manualActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        btnManualAB = TextView(this).apply {
            text = "A ➔ B"
            textSize = 17f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#000000"))
            minimumHeight = dp(46)
            background = roundRect("#F5A623", 14)
            setOnClickListener { onManualHopTap(true) }
        }
        btnManualBA = TextView(this).apply {
            text = "B ➔ A"
            textSize = 17f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFFFFF"))
            minimumHeight = dp(46)
            background = roundRect("#0974DF", 14)
            setOnClickListener { onManualHopTap(false) }
        }
        manualActionsRow.addView(btnManualAB, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(10) })
        manualActionsRow.addView(btnManualBA, LinearLayout.LayoutParams(0, dp(46), 1f))

        bridgeCard.addView(bridgeState)
        bridgeCard.addView(bridgeHeadline)
        bridgeCard.addView(bridgeSub)
        bridgeCard.addView(peerGrid)
        bridgeCard.addView(autoActionsRow)
        bridgeCard.addView(manualActionsRow)

        // Prompts Group
        val promptsHeader = makeSectionHeader("PROMPTS")
        val promptsGroup = makeGroupedList(
            listOf(
                makeListRow("Copy Architect Rule", "Copy ›", "#FFB340") {
                    copyToClipboard("Baton Contract A", EnvelopeParser.buildPeerContract(true), "Architect rule copied")
                },
                makeListRow("Copy Builder Rule", "Copy ›", "#FFB340") {
                    copyToClipboard("Baton Contract B", EnvelopeParser.buildPeerContract(false), "Builder rule copied")
                }
            )
        )

        // System & Overlay Group
        val systemHeader = makeSectionHeader("SYSTEM & OVERLAY")
        val accessRow = makeDynamicListRow("Accessibility Service") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        accessValue = accessRow.second

        val batteryRow = makeDynamicListRow("Battery Optimization") {
            openBatterySettings()
        }
        batteryValue = batteryRow.second

        val maxTurnsRow = makeDynamicListRow("Max Auto Turns") {
            val next = RelayStore.cycleMaxTurns(applicationContext)
            Toast.makeText(this, "Max turns set to $next", Toast.LENGTH_SHORT).show()
            refreshUi()
        }
        maxTurnsValue = maxTurnsRow.second

        val alertRow = makeListRow("Hindi Voice Alert", "Test Sound ›", "#FFB340") {
            BatonNotifier.alert(applicationContext, "Baton Test Alert", "Voice notification check")
            Toast.makeText(this, "Playing Hindi voice alert…", Toast.LENGTH_SHORT).show()
        }

        val bubbleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        bubbleRow.addView(TextView(this).apply {
            text = "Floating Bubble"
            textSize = 17f
            setTextColor(Color.parseColor("#FFFFFF"))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        bubbleSwitch = AppleSwitchView(this).apply {
            checked = RelayStore.overlayVisible
            setOnClickListener {
                RelayStore.toggleOverlay()
                refreshUi()
            }
        }
        bubbleRow.addView(bubbleSwitch, LinearLayout.LayoutParams(dp(51), dp(31)))

        val systemGroup = makeGroupedList(
            listOf(accessRow.first, batteryRow.first, maxTurnsRow.first, alertRow, bubbleRow)
        )

        viewRelay.addView(titleRow)
        viewRelay.addView(segmentedTrack, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(16) })
        viewRelay.addView(bridgeCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(20) })
        viewRelay.addView(promptsHeader)
        viewRelay.addView(promptsGroup, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(20) })
        viewRelay.addView(systemHeader)
        viewRelay.addView(systemGroup)

        // ================= TAB 2: ACTIVITY =================
        viewActivity = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val actHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(16))
        }
        actHeader.addView(TextView(this).apply {
            text = "Activity"
            textSize = 34f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = -0.02f
            setTextColor(Color.parseColor("#FFFFFF"))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        actHeader.addView(TextView(this).apply {
            text = "Copy Log"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFB340"))
            gravity = Gravity.CENTER
            minimumHeight = dp(36)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = roundRect("#3D787880", 999)
            setOnClickListener {
                copyToClipboard("Baton Log", RelayStore.buildLogReport(), "Full log copied")
            }
        })

        val logCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = roundRect("#1C1C1E", 22)
        }
        logText = TextView(this).apply {
            textSize = 13.5f
            typeface = Typeface.MONOSPACE
            setLineSpacing(dpF(4f), 1f)
            setTextColor(Color.parseColor("#E5E5EA"))
            setTextIsSelectable(true)
        }
        logCard.addView(logText)

        viewActivity.addView(actHeader)
        viewActivity.addView(logCard)

        scrollContent.addView(viewRelay)
        scrollContent.addView(viewActivity)
        scroll.addView(scrollContent)

        mainCol.addView(toolbar)
        mainCol.addView(toolbarDivider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
        mainCol.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Floating Bottom Tab Bar
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E61E1E20"))
                cornerRadius = dp(28).toFloat()
                setStroke(1, Color.parseColor("#24FFFFFF"))
            }
        }

        val relayPair = makeTabButton("Relay", isRelay = true) { switchTab(true) }
        tabRelay = relayPair.first
        tabRelayIcon = relayPair.second
        tabRelayLabel = relayPair.third

        val actPair = makeTabButton("Activity", isRelay = false) { switchTab(false) }
        tabActivity = actPair.first
        tabActivityIcon = actPair.second
        tabActivityLabel = actPair.third

        tabBar.addView(tabRelay, LinearLayout.LayoutParams(0, dp(48), 1f))
        tabBar.addView(tabActivity, LinearLayout.LayoutParams(0, dp(48), 1f))

        val tabParams = FrameLayout.LayoutParams(dp(300), dp(58), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(16)
        }

        outer.addView(mainCol, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        outer.addView(tabBar, tabParams)

        ViewCompat.setOnApplyWindowInsetsListener(outer) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            toolbar.setPadding(dp(20), bars.top + dp(8), dp(20), dp(8))
            tabParams.bottomMargin = bars.bottom + dp(14)
            tabBar.layoutParams = tabParams
            scroll.setPadding(dp(18), dp(12), dp(18), bars.bottom + dp(104))
            insets
        }

        setContentView(outer)
        switchTab(true)
    }

    private fun onPrimaryAutoTap() {
        if (!RelayStore.isServiceConnected) {
            Toast.makeText(this, "Enable Accessibility Service first", Toast.LENGTH_SHORT).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        if (!relayModeAuto) {
            setRelayMode(true)
        }
        val shouldStart = !RelayStore.autoRunning
        RelayStore.onAutoActionRequested?.invoke(shouldStart)
    }

    private fun onManualHopTap(aToB: Boolean) {
        if (!RelayStore.isServiceConnected) {
            Toast.makeText(this, "Enable Accessibility Service first", Toast.LENGTH_SHORT).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        RelayStore.onManualHopRequested?.invoke(aToB)
    }

    private fun setRelayMode(auto: Boolean) {
        relayModeAuto = auto
        segAuto.background = if (auto) roundRect("#636366", 7) else null
        segAuto.setTypeface(null, if (auto) Typeface.BOLD else Typeface.NORMAL)
        segManual.background = if (!auto) roundRect("#636366", 7) else null
        segManual.setTypeface(null, if (!auto) Typeface.BOLD else Typeface.NORMAL)
        autoActionsRow.visibility = if (auto || RelayStore.autoRunning) View.VISIBLE else View.GONE
        manualActionsRow.visibility = if (!auto && !RelayStore.autoRunning) View.VISIBLE else View.GONE
        btnAuto.text = if (RelayStore.autoRunning) "Stop Auto" else "Start Auto"
    }

    private fun switchTab(showRelay: Boolean) {
        viewRelay.visibility = if (showRelay) View.VISIBLE else View.GONE
        viewActivity.visibility = if (showRelay) View.GONE else View.VISIBLE

        val activeColor = Color.parseColor("#FFB340")
        val mutedColor = Color.parseColor("#99EBEBF5")

        tabRelay.background = if (showRelay) roundRect("#1AFFFFFF", 24) else null
        tabRelayIcon.setTintColor(if (showRelay) activeColor else mutedColor)
        tabRelayLabel.setTextColor(if (showRelay) activeColor else mutedColor)

        tabActivity.background = if (!showRelay) roundRect("#1AFFFFFF", 24) else null
        tabActivityIcon.setTintColor(if (!showRelay) activeColor else mutedColor)
        tabActivityLabel.setTextColor(if (!showRelay) activeColor else mutedColor)
    }

    private fun makeTabButton(
        label: String,
        isRelay: Boolean,
        onClick: () -> Unit
    ): Triple<LinearLayout, TabIconView, TextView> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setOnClickListener { onClick() }
        }
        val icon = TabIconView(this, isRelay)
        val txt = TextView(this).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(3), 0, 0)
        }
        box.addView(icon, LinearLayout.LayoutParams(dp(22), dp(22)))
        box.addView(txt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return Triple(box, icon, txt)
    }

    private fun makeSectionHeader(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(Color.parseColor("#99EBEBF5"))
            letterSpacing = 0.02f
            setPadding(dp(16), 0, dp(16), dp(8))
        }
    }

    private fun makeGroupedList(rows: List<View>): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect("#1C1C1E", 22)
        }
        rows.forEachIndexed { idx, row ->
            if (idx > 0) {
                val sep = View(this).apply {
                    setBackgroundColor(Color.parseColor("#99545458"))
                }
                card.addView(sep, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    marginStart = dp(16)
                })
            }
            card.addView(row)
        }
        return card
    }

    private fun makeListRow(
        title: String,
        value: String,
        valueHex: String,
        onClick: () -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { onClick() }
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 17f
            setTextColor(Color.parseColor("#FFFFFF"))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply {
            text = value
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(valueHex))
        })
        return row
    }

    private fun makeDynamicListRow(title: String, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { onClick() }
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 17f
            setTextColor(Color.parseColor("#FFFFFF"))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val valView = TextView(this).apply {
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        }
        row.addView(valView)
        return Pair(row, valView)
    }

    private fun roundRect(bgHex: String, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun openBatterySettings() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Battery already unrestricted", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            })
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun copyToClipboard(label: String, text: String, toast: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        RelayStore.addListener(storeListener)
        refreshUi()
    }

    override fun onPause() {
        super.onPause()
        RelayStore.removeListener(storeListener)
    }

    private fun refreshUi() {
        sessionMeta.text = "Session ${RelayStore.sessionId} · ${RelayStore.turnCounter} / ${RelayStore.maxTurns}"

        val connected = RelayStore.isServiceConnected
        val running = RelayStore.autoRunning
        val reasonPart = if (!RelayStore.pauseReason.isNullOrBlank()) " (${RelayStore.pauseReason})" else ""

        when {
            !connected -> {
                statusChip.background = roundRect("#29FF453A", 999)
                statusDot.background = roundRect("#FF453A", 999)
                statusWord.setTextColor(Color.parseColor("#FF453A"))
                statusWord.text = "Off"
            }
            running -> {
                statusChip.background = roundRect("#29FFB340", 999)
                statusDot.background = roundRect("#FFB340", 999)
                statusWord.setTextColor(Color.parseColor("#FFB340"))
                statusWord.text = "Running"
            }
            else -> {
                statusChip.background = roundRect("#2930D158", 999)
                statusDot.background = roundRect("#30D158", 999)
                statusWord.setTextColor(Color.parseColor("#30D158"))
                statusWord.text = "Ready"
            }
        }

        val appA = AppProfiles.getAppA().displayName
        val appB = AppProfiles.getAppB().displayName
        bridgeState.text = "${RelayStore.state.name}$reasonPart · Turn ${RelayStore.turnCounter} of ${RelayStore.maxTurns}"
        bridgeHeadline.text = "$appA → $appB"
        nameA.text = "$appA ▾"
        nameB.text = "$appB ▾"

        if (running) {
            autoActionsRow.visibility = View.VISIBLE
            manualActionsRow.visibility = View.GONE
            btnAuto.text = "Stop Auto"
            btnAuto.setTextColor(Color.parseColor("#FFFFFF"))
            btnAuto.background = roundRect("#FF453A", 14)
        } else {
            autoActionsRow.visibility = if (relayModeAuto) View.VISIBLE else View.GONE
            manualActionsRow.visibility = if (relayModeAuto) View.GONE else View.VISIBLE
            btnAuto.text = "Start Auto"
            btnAuto.setTextColor(Color.parseColor("#000000"))
            btnAuto.background = roundRect("#F5A623", 14)
        }

        if (connected) {
            accessValue.text = "Active"
            accessValue.setTextColor(Color.parseColor("#30D158"))
        } else {
            accessValue.text = "Enable ›"
            accessValue.setTextColor(Color.parseColor("#FFB340"))
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            batteryValue.text = "Exempt"
            batteryValue.setTextColor(Color.parseColor("#30D158"))
        } else {
            batteryValue.text = "Fix ›"
            batteryValue.setTextColor(Color.parseColor("#FFB340"))
        }

        maxTurnsValue.text = "${RelayStore.maxTurns} turns ›"
        maxTurnsValue.setTextColor(Color.parseColor("#FFB340"))

        bubbleSwitch.setCheckedState(RelayStore.overlayVisible)
        logText.text = RelayStore.buildLogReport()
    }

    private class BatonMarkView(context: Context) : View(context) {
        private val amberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F5A623")
            style = Paint.Style.FILL
        }
        private val bluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#3F9EFF")
            style = Paint.Style.FILL
        }
        private val amberStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F5A623")
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val blueStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#3F9EFF")
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = width.coerceAtMost(height) / 24f
            amberStroke.strokeWidth = 2f * s
            blueStroke.strokeWidth = 2f * s

            canvas.drawCircle(6.5f * s, 12f * s, 3.2f * s, amberPaint)
            canvas.drawCircle(17.5f * s, 12f * s, 3.2f * s, bluePaint)

            val p1 = Path().apply {
                moveTo(9.5f * s, 10.2f * s)
                quadTo(12f * s, 8.2f * s, 14.5f * s, 10.2f * s)
            }
            val p2 = Path().apply {
                moveTo(14.5f * s, 13.8f * s)
                quadTo(12f * s, 15.8f * s, 9.5f * s, 13.8f * s)
            }
            canvas.drawPath(p1, amberStroke)
            canvas.drawPath(p2, blueStroke)
        }
    }

    private class TabIconView(context: Context, private val isRelay: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        fun setTintColor(color: Int) {
            paint.color = color
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = width.coerceAtMost(height) / 24f
            paint.strokeWidth = 2f * s
            if (isRelay) {
                canvas.drawLine(7f * s, 17f * s, 16.5f * s, 7.5f * s, paint)
                val head = Path().apply {
                    moveTo(9f * s, 7f * s)
                    lineTo(17f * s, 7f * s)
                    lineTo(17f * s, 15f * s)
                }
                canvas.drawPath(head, paint)
            } else {
                canvas.drawLine(4f * s, 6f * s, 20f * s, 6f * s, paint)
                canvas.drawLine(4f * s, 12f * s, 20f * s, 12f * s, paint)
                canvas.drawLine(4f * s, 18f * s, 14f * s, 18f * s, paint)
            }
        }
    }

    private class AppleSwitchView(context: Context) : View(context) {
        var checked: Boolean = true
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        private val rect = RectF()

        fun setCheckedState(isChecked: Boolean) {
            if (checked != isChecked) {
                checked = isChecked
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            rect.set(0f, 0f, w, h)
            trackPaint.color = Color.parseColor(if (checked) "#30D158" else "#39393D")
            canvas.drawRoundRect(rect, h / 2f, h / 2f, trackPaint)

            val pad = h * (2f / 31f)
            val r = (h - 2f * pad) / 2f
            val cx = if (checked) w - pad - r else pad + r
            canvas.drawCircle(cx, h / 2f, r, thumbPaint)
        }
    }
}
