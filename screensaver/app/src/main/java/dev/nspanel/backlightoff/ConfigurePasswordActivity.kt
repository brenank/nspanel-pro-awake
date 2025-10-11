package dev.nspanel.backlightoff

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

class ConfigurePasswordActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_password)

        val passwordInput = findViewById<EditText>(R.id.password_input)
        val showPassword = findViewById<CheckBox>(R.id.show_password_checkbox)
        val statusView = findViewById<TextView>(R.id.status_text)
        val saveButton = findViewById<Button>(R.id.save_button)
        val clearButton = findViewById<Button>(R.id.clear_button)

        passwordInput.setText(PasswordStore.getPassword(applicationContext).orEmpty())

        showPassword.setOnCheckedChangeListener { _, isChecked ->
            val method = if (isChecked) {
                HideReturnsTransformationMethod.getInstance()
            } else {
                PasswordTransformationMethod.getInstance()
            }
            passwordInput.transformationMethod = method
            passwordInput.setSelection(passwordInput.text?.length ?: 0)
        }

        saveButton.setOnClickListener {
            val value = passwordInput.text?.toString()?.trim().orEmpty()
            PasswordStore.setPassword(applicationContext, value)
            statusView.visibility = View.VISIBLE
            statusView.setText(R.string.status_password_saved)
            Toast.makeText(this, R.string.toast_password_saved, Toast.LENGTH_SHORT).show()
            startOrRefreshService()
        }

        clearButton.setOnClickListener {
            PasswordStore.setPassword(applicationContext, null)
            passwordInput.text = null
            statusView.visibility = View.VISIBLE
            statusView.setText(R.string.status_password_cleared)
            Toast.makeText(this, R.string.toast_password_cleared, Toast.LENGTH_SHORT).show()
            startOrRefreshService()
        }
    }

    private fun startOrRefreshService() {
        val intent = Intent(this, FullyDisplaySyncService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }
}
