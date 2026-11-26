package com.example.mysoshaven.ui.home

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.widget.ImageView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.mysoshaven.R
import com.example.mysoshaven.service.HealthConnectManager
import com.example.mysoshaven.service.HealthConnectWorker
import com.example.mysoshaven.service.LiveLocationService
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class HomeActivity : AppCompatActivity() {

    private lateinit var navHome: ImageView
    private lateinit var navLive: ImageView
    private lateinit var navSafeZone: ImageView
    private lateinit var navContacts: ImageView
    private lateinit var navProfile: ImageView

    // Fragments created once — reused on every tab switch via hide/show
    private val homeFragment     = HomepageFragment()
    private val liveFragment     = LiveLocationFragment()
    private val safeZoneFragment = SafeZoneFragment()
    private val circlesFragment  = CirclesFragment()
    private val profileFragment  = ProfileFragment()

    private var activeFragment: Fragment = homeFragment

    // Resolved once at startup — never changes
    private var selectableItemBgResource: Int = 0

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted   = permissions[Manifest.permission.ACCESS_FINE_LOCATION]   ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fineGranted || coarseGranted) checkAndRequestBackgroundPermission()
    }

    private val requestBackgroundPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { startLiveLocationService() }

    private val requestActivityPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { checkAndRequestBackgroundPermission() }

    private val requestHealthPermissions = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { granted ->
        if (granted.containsAll(HealthConnectManager.PERMISSIONS)) {
            scheduleHealthConnectPolling()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        // Cache the selectable background resource ID once
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        selectableItemBgResource = tv.resourceId

        navHome     = findViewById(R.id.navHome)
        navLive     = findViewById(R.id.navLive)
        navSafeZone = findViewById(R.id.navSafeZone)
        navContacts = findViewById(R.id.navContacts)
        navProfile  = findViewById(R.id.navProfile)

        // Add all fragments once; hide all except home
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .add(R.id.fragmentContainer, profileFragment).hide(profileFragment)
                .add(R.id.fragmentContainer, circlesFragment).hide(circlesFragment)
                .add(R.id.fragmentContainer, safeZoneFragment).hide(safeZoneFragment)
                .add(R.id.fragmentContainer, liveFragment).hide(liveFragment)
                .add(R.id.fragmentContainer, homeFragment)
                .commit()
            highlightNav(navHome)
        }

        navHome.setOnClickListener     { switchTab(navHome,     homeFragment) }
        navLive.setOnClickListener     { switchTab(navLive,     liveFragment) }
        navSafeZone.setOnClickListener { switchTab(navSafeZone, safeZoneFragment) }
        navContacts.setOnClickListener { switchTab(navContacts, circlesFragment) }
        navProfile.setOnClickListener  { switchTab(navProfile,  profileFragment) }

        handleSosIntent(intent)
        checkAndRequestPermissions()
        checkFullScreenIntentPermission()
        checkAndRequestHealthConnectPermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSosIntent(intent)
    }

    private fun handleSosIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("FROM_SOS", false) != true) return
        startService(Intent(this, LiveLocationService::class.java).apply { action = "STOP_ALARM" })

        val lat = intent.getDoubleExtra("SOS_LAT", 0.0)
        val lng = intent.getDoubleExtra("SOS_LNG", 0.0)
        if (lat != 0.0 && lng != 0.0) {
            val gmmUri = android.net.Uri.parse("geo:$lat,$lng?q=$lat,$lng(Emergency Location)")
            val mapIntent = Intent(Intent.ACTION_VIEW, gmmUri).apply {
                setPackage("com.google.android.apps.maps")
            }
            try {
                startActivity(mapIntent)
            } catch (e: Exception) {
                android.widget.Toast.makeText(this, "Google Maps not installed", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        intent.removeExtra("FROM_SOS")
    }

    private fun switchTab(selectedNav: ImageView, fragment: Fragment) {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
        if (activeFragment === fragment) return  // already on this tab — do nothing
        resetNavIcons()
        highlightNav(selectedNav)
        supportFragmentManager.beginTransaction()
            .hide(activeFragment)
            .show(fragment)
            .commit()
        activeFragment = fragment
    }

    private fun highlightNav(nav: ImageView) {
        nav.background = ContextCompat.getDrawable(this, R.drawable.bg_pill_purple_light)
        nav.setColorFilter(ContextCompat.getColor(this, R.color.primaryPurple))
    }

    private fun resetNavIcons() {
        listOf(navHome, navLive, navSafeZone, navContacts, navProfile).forEach { icon ->
            icon.setBackgroundResource(selectableItemBgResource)
            icon.setColorFilter(ContextCompat.getColor(this, R.color.nav_icon_inactive))
        }
    }

    private fun checkAndRequestPermissions() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            checkAndRequestBackgroundPermission()
        } else {
            val perms = mutableListOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                perms.add(Manifest.permission.ACTIVITY_RECOGNITION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissionLauncher.launch(perms.toTypedArray())
        }
    }

    private fun checkAndRequestBackgroundPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasActivity   = ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
            val hasBackground = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
            when {
                !hasActivity   -> requestActivityPermissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                !hasBackground -> requestBackgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                else           -> startLiveLocationService()
            }
        } else {
            startLiveLocationService()
        }
    }

    private fun startLiveLocationService() {
        ContextCompat.startForegroundService(this, Intent(this, LiveLocationService::class.java))
    }

    private fun checkAndRequestHealthConnectPermissions() {
        val manager = HealthConnectManager(this)
        if (!manager.isAvailable()) return
        lifecycleScope.launch {
            if (manager.hasAllPermissions()) {
                scheduleHealthConnectPolling()
            } else {
                requestHealthPermissions.launch(HealthConnectManager.PERMISSIONS)
            }
        }
    }

    private fun scheduleHealthConnectPolling() {
        val request = PeriodicWorkRequestBuilder<HealthConnectWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            HealthConnectWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    private fun checkFullScreenIntentPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = getSystemService(NotificationManager::class.java)
            if (!nm.canUseFullScreenIntent()) {
                AlertDialog.Builder(this)
                    .setTitle("Emergency Alert Permission Required")
                    .setMessage(
                        "MySOS Haven needs permission to show the emergency countdown " +
                        "screen even when your phone is locked.\n\n" +
                        "Please tap 'Grant' and enable it for MySOS Haven."
                    )
                    .setPositiveButton("Grant") { _, _ ->
                        startActivity(
                            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                                data = Uri.parse("package:$packageName")
                            }
                        )
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }
}
