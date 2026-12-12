package com.taxigroupe.tn.data.model

enum class UserRole {
    DRIVER,
    USER;

    companion object {
        fun from(value: String?): UserRole =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: USER
    }
}
