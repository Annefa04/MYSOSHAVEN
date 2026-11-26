package com.example.mysoshaven.ui.home

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import coil.load
import coil.transform.CircleCropTransformation
import com.example.mysoshaven.R
import com.google.android.material.bottomsheet.BottomSheetDialogFragment

class PersonDetailBottomSheetFragment : BottomSheetDialogFragment() {

    private var name: String? = null
    private var location: String? = null
    private var time: String? = null
    private var battery: Int? = null
    private var phone: String? = null
    private var motionStatus: String? = null
    private var profilePictureUrl: String? = null
    private var heartRate: Int? = null

    var onDismiss: (() -> Unit)? = null

    companion object {
        fun newInstance(
            name: String,
            location: String,
            time: String,
            battery: Int,
            phone: String,
            motionStatus: String? = "STILL",
            profilePictureUrl: String? = null,
            heartRate: Int? = null
        ): PersonDetailBottomSheetFragment {
            val fragment = PersonDetailBottomSheetFragment()
            val args = Bundle()
            args.putString("name", name)
            args.putString("location", location)
            args.putString("time", time)
            args.putInt("battery", battery)
            args.putString("phone", phone)
            args.putString("motionStatus", motionStatus)
            args.putString("profilePictureUrl", profilePictureUrl)
            if (heartRate != null) args.putInt("heartRate", heartRate)
            fragment.arguments = args
            return fragment
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        name              = arguments?.getString("name")
        location          = arguments?.getString("location")
        time              = arguments?.getString("time")
        battery           = arguments?.getInt("battery")
        phone             = arguments?.getString("phone")
        motionStatus      = arguments?.getString("motionStatus")
        profilePictureUrl = arguments?.getString("profilePictureUrl")
        heartRate         = if (arguments?.containsKey("heartRate") == true) arguments?.getInt("heartRate") else null
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.dialog_person_detail, container, false)

        // ── Profile photo / letter avatar ──────────────────────────────────────
        val ivPhoto   = view.findViewById<ImageView>(R.id.ivDetailProfilePhoto)
        val tvLetter  = view.findViewById<TextView>(R.id.tvDetailLetter)

        if (!profilePictureUrl.isNullOrEmpty()) {
            ivPhoto.visibility = View.VISIBLE
            tvLetter.visibility = View.GONE
            ivPhoto.load(profilePictureUrl) {
                crossfade(true)
                transformations(CircleCropTransformation())
                placeholder(R.drawable.ic_nav_profile)
                error(R.drawable.ic_nav_profile)
            }
        } else {
            ivPhoto.visibility = View.GONE
            tvLetter.visibility = View.VISIBLE
            tvLetter.text = name?.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        }

        // ── Text fields ────────────────────────────────────────────────────────
        view.findViewById<TextView>(R.id.tvDetailName).text = name

        val tvStatus = view.findViewById<TextView>(R.id.tvDetailStatus)
        val ivMotion = view.findViewById<ImageView>(R.id.ivMotionIcon)

        when (motionStatus) {
            "RUNNING" -> {
                tvStatus.text = "Running near $location"
                ivMotion.setImageResource(R.drawable.ic_running)
            }
            "IN_VEHICLE", "DRIVING" -> {
                tvStatus.text = "Driving near $location"
                ivMotion.setImageResource(R.drawable.ic_driving)
            }
            "WALKING" -> {
                tvStatus.text = "Walking near $location"
                ivMotion.setImageResource(R.drawable.ic_walking)
            }
            else -> {
                tvStatus.text = "At $location"
                ivMotion.setImageResource(R.drawable.ic_custom_map_marker)
            }
        }

        view.findViewById<TextView>(R.id.tvDetailTime).text = time
        view.findViewById<TextView>(R.id.tvDetailBattery).text =
            if ((battery ?: -1) >= 0) "$battery%" else "--"

        // ── Heart Rate ─────────────────────────────────────────────────────────
        val tvDetailHr     = view.findViewById<TextView>(R.id.tvDetailHeartRate)
        val tvDetailStress = view.findViewById<TextView>(R.id.tvDetailStress)
        val hr = heartRate
        if (hr != null) {
            tvDetailHr.text = "$hr BPM"
            val isWorkout = motionStatus == "RUNNING" || motionStatus == "WALKING" || motionStatus == "ON_BICYCLE"
            val (label, bgRes, colorRes) = when {
                isWorkout -> Triple("Exercise", R.drawable.bg_pill_blue_light,   R.color.blue_primary)
                hr <= 59  -> Triple("Resting",  R.drawable.bg_pill_green_light,  R.color.green_safe)
                hr <= 80  -> Triple("Normal",   R.drawable.bg_pill_green_light,  R.color.green_safe)
                hr <= 100 -> Triple("Elevated", R.drawable.bg_pill_yellow_light, R.color.orange_moving)
                else      -> Triple("High",     R.drawable.bg_pill_red_light,    R.color.red_sos)
            }
            tvDetailStress.text = label
            tvDetailStress.setBackgroundResource(bgRes)
            tvDetailStress.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), colorRes))
        } else {
            tvDetailHr.text    = "-- BPM"
            tvDetailStress.text = "No data"
        }

        view.findViewById<View>(R.id.btnCallDetail).setOnClickListener {
            phone?.let { num ->
                val intent = android.content.Intent(android.content.Intent.ACTION_DIAL)
                intent.data = android.net.Uri.parse("tel:$num")
                startActivity(intent)
            }
        }

        return view
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        super.onDismiss(dialog)
        onDismiss?.invoke()
    }

    override fun getTheme(): Int = R.style.CustomBottomSheetDialogTheme
}
