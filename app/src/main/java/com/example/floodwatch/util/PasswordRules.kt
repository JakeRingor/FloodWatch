package com.example.floodwatch.util

object PasswordRules {
    const val ERROR_MESSAGE =
        "Password must be at least 12 characters with uppercase, number, and special character (!@#$%^&*)."

    private val strongPassword = Regex("^(?=.*[A-Z])(?=.*[0-9])(?=.*[!@#\$%^&*]).{12,}\$")

    // Unlike email addresses, leading and trailing spaces are part of the secret.
    fun readSecret(input: CharSequence?): String = input?.toString().orEmpty()

    fun isValid(password: String): Boolean = strongPassword.matches(password)
}
