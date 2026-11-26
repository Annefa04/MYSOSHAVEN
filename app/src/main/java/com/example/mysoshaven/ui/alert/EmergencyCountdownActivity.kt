package com.example.mysoshaven.ui.alert

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.media.AudioManager
import android.media.ToneGenerator
import android.util.Log
import android.view.WindowManager
import android.widget.TextView
import com.google.android.material.progressindicator.CircularProgressIndicator
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.mysoshaven.R
import com.example.mysoshaven.repository.LiveLocationRepository
import com.example.mysoshaven.utils.MetricsLogger
import com.example.mysoshaven.utils.SessionManager
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class EmergencyCountdownActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "EmergencyCountdownAct"
        private const val COUNTDOWN_TIME_MS = 15000L
        private const val COUNTDOWN_INTERVAL_MS = 1000L
    }

    private lateinit var tvAnomalyReason: TextView
    private lateinit var tvCountdownNumber: TextView
    private lateinit var pbCountdownCircle: CircularProgressIndicator
    private lateinit var btnCancelAlert: MaterialButton

    private var countDownTimer: CountDownTimer? = null
    private var toneGenerator: ToneGenerator? = null
    private var vibrator: Vibrator? = null
    private var userId: Int = -1
    private var reason: String = "Unknown Anomaly"
    private var scenarioType: String = MetricsLogger.SCENARIO_MANUAL
    private var detectionT1Ms: Long = 0L
    
    private val repository = LiveLocationRepository()
    private val activityJob = SupervisorJob()
    // SupervisorJob keeps the SOS dispatch alive even if the activity is paused/rotated
    private val activityScope = CoroutineScope(activityJob + Dispatchers.Main)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // A second emergency triggered while this screen is already visible — restart countdown.
        userId        = intent.getIntExtra("USER_ID", userId)
        reason        = intent.getStringExtra("ANOMALY_REASON")  ?: reason
        scenarioType  = intent.getStringExtra("SCENARIO_TYPE")   ?: scenarioType
        detectionT1Ms = intent.getLongExtra("DETECTION_T1_MS", System.currentTimeMillis())
        tvAnomalyReason.text = reason
        btnCancelAlert.text  = "Cancel Alert"
        countDownTimer?.cancel()
        startCountdown()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        // Treat back-button the same as Cancel so state is always cleaned up.
        cancelAlertFlow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // ── Wake screen and show over lock screen ─────────────────────────────
        // Must be called BEFORE super.onCreate / setContentView so the window
        // flags take effect before the layout is drawn.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            // Dismiss keyguard (swipe-to-unlock) automatically so the countdown
            // is immediately visible without the user needing to unlock first.
            (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager)
                .requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED  or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON    or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON    or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        // Keep screen on while countdown is active
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_emergency_countdown)

        tvAnomalyReason = findViewById(R.id.tvAnomalyReason)
        tvCountdownNumber = findViewById(R.id.tvCountdownNumber)
        pbCountdownCircle = findViewById(R.id.pbCountdownCircle)
        btnCancelAlert = findViewById(R.id.btnCancelAlert)

        userId        = intent.getIntExtra("USER_ID", -1)
        reason        = intent.getStringExtra("ANOMALY_REASON")  ?: "Critical Anomaly"
        scenarioType  = intent.getStringExtra("SCENARIO_TYPE")   ?: MetricsLogger.SCENARIO_MANUAL
        detectionT1Ms = intent.getLongExtra("DETECTION_T1_MS", System.currentTimeMillis())

        if (userId == -1) {
            val sessionManager = SessionManager(this)
            userId = sessionManager.getUserId()
        }

        tvAnomalyReason.text = reason

        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize ToneGenerator", e)
        }
        
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

        btnCancelAlert.setOnClickListener {
            cancelAlertFlow()
        }

        startCountdown()
    }

    private fun startCountdown() {
        pbCountdownCircle.max = (COUNTDOWN_TIME_MS / 1000).toInt()
        pbCountdownCircle.setProgressCompat(pbCountdownCircle.max, false)

        countDownTimer = object : CountDownTimer(COUNTDOWN_TIME_MS, COUNTDOWN_INTERVAL_MS) {
            override fun onTick(millisUntilFinished: Long) {
                val secondsRemaining = (millisUntilFinished / 1000).toInt()
                tvCountdownNumber.text = secondsRemaining.toString()
                pbCountdownCircle.setProgressCompat(secondsRemaining, true)

                // Beep sound on every second tick
                try {
                    toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 200)
                } catch (e: Exception) {
                    Log.e(TAG, "Error playing beep tone", e)
                }
                
                // Vibrate on every second tick to get user's attention
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator?.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator?.vibrate(200)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error vibrating", e)
                }
            }

            override fun onFinish() {
                tvCountdownNumber.text = "0"
                pbCountdownCircle.progress = 0
                dispatchSosAlert()
            }
        }.start()
    }

    private fun cancelAlertFlow() {
        countDownTimer?.cancel()
        releaseToneGenerator()
        vibrator?.cancel()

        // Metric A — False Positive: detection fired but user cancelled
        MetricsLogger.logSosCancelled(userId, scenarioType, detectionT1Ms)

        startService(Intent(this, com.example.mysoshaven.service.LiveLocationService::class.java).apply {
            action = "STOP_ALARM"
        })
        activityScope.launch {
            repository.deactivateSos(userId)
        }

        Toast.makeText(this, "Emergency alert cancelled. You are marked safe.", Toast.LENGTH_LONG).show()
        startActivity(Intent(this, com.example.mysoshaven.ui.home.HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    private fun dispatchSosAlert() {
        releaseToneGenerator()
        vibrator?.cancel()
        Log.w(TAG, "Countdown completed! Dispatching SOS alert...")

        Toast.makeText(this, "Dispatching Emergency SOS Alert!", Toast.LENGTH_SHORT).show()

        activityScope.launch {
            try {
                // Metric A — True Positive: countdown completed, SOS dispatched
                MetricsLogger.logSosConfirmed(userId, scenarioType, detectionT1Ms)

                val result = repository.triggerSos(userId, null, null, "Automatic", detectionT1Ms)
                if (result.isSuccess) {
                    Toast.makeText(this@EmergencyCountdownActivity, "SOS sent! Tap 'I AM SAFE' once you are okay.", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this@EmergencyCountdownActivity, "Failed to dispatch SOS: ${result.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error dispatching SOS", e)
            } finally {
                // Location stays frozen — only unfreezes when user taps I AM SAFE
                tvCountdownNumber.text = "!"
                tvAnomalyReason.text = "SOS DISPATCHED — Tap below when you are safe"
                btnCancelAlert.text = "I AM SAFE"
            }
        }
    }

    private fun releaseToneGenerator() {
        try {
            toneGenerator?.release()
            toneGenerator = null
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing ToneGenerator", e)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        countDownTimer?.cancel()
        releaseToneGenerator()
        vibrator?.cancel()
        activityJob.cancel()
    }
}
