package com.worklyindia.aivoice

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Geocoder
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.ActivityCompat
import java.util.Calendar
import java.util.Locale

/** My Account: profile fields and avatar are stored only in this app's private local preferences. */
class MyAccountActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("chatwork_local_profile", Context.MODE_PRIVATE) }
    private val ink get() = ChatWorkTheme.color(this, 0xFFECEEF2.toInt())
    private val muted get() = ChatWorkTheme.color(this, 0xFF9BA3AF.toInt())
    private val page get() = ChatWorkTheme.color(this, 0xFF0E1013.toInt())
    private val surface get() = ChatWorkTheme.color(this, 0xFF171A1F.toInt())
    private val border get() = ChatWorkTheme.color(this, 0xFF303640.toInt())
    private val accent = 0xFF83B4FF.toInt()
    private var editing = false
    private var avatarUri = ""
    private var email = ""
    private var locationText = ""
    private lateinit var nameInput: EditText
    private lateinit var birthdayValue: TextView
    private lateinit var locationValue: TextView
    private lateinit var avatar: ImageView
    private lateinit var editAction: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatWorkTheme.applyWindow(this)
        avatarUri = prefs.getString(KEY_AVATAR, "").orEmpty()
        locationText = prefs.getString(KEY_LOCATION, "").orEmpty()
        email = emailFromSession().orEmpty()
        render()
        if (locationText.isBlank()) requestPhoneLocation()
    }

    private fun render() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(page)
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 34f
            setTextColor(ink)
            gravity = Gravity.CENTER
            setOnClickListener { finish() }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(42), dp(48)))
        header.addView(TextView(this).apply {
            text = "My Account"
            textSize = 23f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(ink)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        editAction = TextView(this).apply {
            text = if (editing) "Save" else "✎ Edit"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(8), dp(10))
            setOnClickListener {
                if (editing) saveProfile() else {
                    editing = true
                    render()
                }
            }
        }
        header.addView(editAction)
        root.addView(header)
        val divider = View(this).apply { setBackgroundColor(border) }
        root.addView(divider, LinearLayout.LayoutParams(-1, dp(1)))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(body)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        avatar = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = circleBackground(surface, border)
            clipToOutline = true
            setImageResource(android.R.drawable.ic_menu_myplaces)
            if (avatarUri.isNotBlank()) runCatching { setImageURI(Uri.parse(avatarUri)) }
            if (editing) setOnClickListener { chooseAvatar() }
        }
        body.addView(avatar, LinearLayout.LayoutParams(dp(112), dp(112)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(10)
        })
        body.addView(TextView(this).apply {
            text = if (editing) "Tap photo to change profile picture" else "Profile"
            textSize = 12f
            setTextColor(muted)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(26) })

        addLabel(body, "NAME")
        nameInput = EditText(this).apply {
            setText(prefs.getString(KEY_NAME, "").orEmpty())
            hint = "Your name"
            textSize = 16f
            setTextColor(ink)
            setHintTextColor(muted)
            isEnabled = editing
            isSingleLine = true
            setPadding(dp(14), 0, dp(14), 0)
            background = rounded(surface, dp(12), border)
        }
        body.addView(nameInput, fieldParams())

        addLabel(body, "GMAIL / ACCOUNT")
        body.addView(valueCard(email.ifBlank { "Signed-in account email unavailable" }))

        addLabel(body, "BIRTHDAY")
        birthdayValue = TextView(this).apply {
            text = prefs.getString(KEY_BIRTHDAY, "").takeUnless { it.isNullOrBlank() } ?: "Add birthday"
            textSize = 16f
            setTextColor(if (prefs.getString(KEY_BIRTHDAY, "").isNullOrBlank()) muted else ink)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            background = rounded(surface, dp(12), border)
            isClickable = editing
            setOnClickListener { if (editing) chooseBirthday() }
        }
        body.addView(birthdayValue, fieldParams())

        addLabel(body, "LOCATION · FROM THIS PHONE")
        locationValue = TextView(this).apply {
            text = locationText.ifBlank { "Getting phone location…" }
            textSize = 16f
            setTextColor(if (locationText.isBlank()) muted else ink)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(surface, dp(12), border)
        }
        body.addView(locationValue, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        body.addView(TextView(this).apply {
            text = "Location is detected from your phone and saved locally. It is not manually editable and is not continuously tracked."
            textSize = 12f
            setTextColor(muted)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(24) })

        if (editing) {
            val cancel = TextView(this).apply {
                text = "Cancel"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(muted)
                setPadding(dp(12), dp(14), dp(12), dp(14))
                setOnClickListener { editing = false; render() }
            }
            body.addView(cancel, LinearLayout.LayoutParams(-1, -2))
        }
        setContentView(root)
    }

    private fun addLabel(parent: LinearLayout, value: String) {
        parent.addView(TextView(this).apply {
            text = value
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(muted)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(15); bottomMargin = dp(8) })
    }

    private fun valueCard(value: String) = TextView(this).apply {
        text = value
        textSize = 16f
        setTextColor(ink)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), 0, dp(14), 0)
        background = rounded(surface, dp(12), border)
        maxLines = 2
    }.also { it.layoutParams = fieldParams() }

    private fun fieldParams() = LinearLayout.LayoutParams(-1, dp(54)).apply { bottomMargin = dp(6) }

    private fun saveProfile() {
        prefs.edit()
            .putString(KEY_NAME, nameInput.text.toString().trim())
            .putString(KEY_BIRTHDAY, birthdayValue.text.toString().takeUnless { it == "Add birthday" }.orEmpty())
            .putString(KEY_AVATAR, avatarUri)
            .apply()
        editing = false
        render()
    }

    private fun chooseAvatar() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_AVATAR)
    }

    @Deprecated("Deprecated by Android API; retained for compatibility with the app's minimum SDK")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_AVATAR && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            avatarUri = uri.toString()
            render()
        }
    }

    private fun chooseBirthday() {
        val c = Calendar.getInstance()
        val existing = prefs.getString(KEY_BIRTHDAY, "").orEmpty().split("-")
        val year = existing.getOrNull(0)?.toIntOrNull() ?: c.get(Calendar.YEAR) - 18
        val month = existing.getOrNull(1)?.toIntOrNull()?.minus(1) ?: c.get(Calendar.MONTH)
        val day = existing.getOrNull(2)?.toIntOrNull() ?: c.get(Calendar.DAY_OF_MONTH)
        DatePickerDialog(this, { _, y, m, d ->
            birthdayValue.text = "%04d-%02d-%02d".format(Locale.US, y, m + 1, d)
            birthdayValue.setTextColor(ink)
        }, year, month, day).show()
    }

    private fun requestPhoneLocation() {
        val granted = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQUEST_LOCATION)
            return
        }
        readPhoneLocation()
    }

    private fun readPhoneLocation() {
        if (locationText.isNotBlank()) return
        val manager = getSystemService(LOCATION_SERVICE) as LocationManager
        val location = runCatching {
            val fine = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val providers = if (fine) listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER) else listOf(LocationManager.NETWORK_PROVIDER)
            providers.firstNotNullOfOrNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
        }.getOrNull()
        if (location == null) {
            locationValue.text = "Phone location unavailable · enable Location and reopen"
            return
        }
        locationText = runCatching {
            val address = Geocoder(this, Locale.getDefault()).getFromLocation(location.latitude, location.longitude, 1)?.firstOrNull()
            listOfNotNull(address?.locality, address?.adminArea, address?.countryName).distinct().joinToString(", ")
                .ifBlank { "%.4f, %.4f".format(Locale.US, location.latitude, location.longitude) }
        }.getOrDefault("%.4f, %.4f".format(Locale.US, location.latitude, location.longitude))
        prefs.edit().putString(KEY_LOCATION, locationText).apply()
        if (::locationValue.isInitialized) {
            locationValue.text = locationText
            locationValue.setTextColor(ink)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LOCATION && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) readPhoneLocation()
        else if (requestCode == REQUEST_LOCATION && ::locationValue.isInitialized) locationValue.text = "Location permission not granted"
    }

    private fun emailFromSession(): String? = runCatching {
        val token = SecureDeviceTokenStore.readAccessToken(this) ?: return null
        val payload = token.split(".").getOrNull(1) ?: return null
        val json = org.json.JSONObject(String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8))
        json.optString("email").takeIf { it.contains("@") }
    }.getOrNull()

    private fun rounded(fill: Int, radius: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun circleBackground(fill: Int, stroke: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val KEY_NAME = "profile_name"
        private const val KEY_BIRTHDAY = "profile_birthday"
        private const val KEY_AVATAR = "profile_avatar_uri"
        private const val KEY_LOCATION = "profile_phone_location"
        private const val REQUEST_AVATAR = 4101
        private const val REQUEST_LOCATION = 4102
    }
}
