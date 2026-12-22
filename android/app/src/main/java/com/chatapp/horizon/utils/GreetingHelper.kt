package com.chatapp.horizon.utils

import java.util.Calendar

object GreetingHelper {

    fun getGreeting(name: String?): String {
        val cleanName = name?.trim()?.takeIf { it.isNotEmpty() } ?: "there"
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val template = when (hour) {
            in 0..3 -> "Good midnight, %s!"
            in 4..11 -> "Good morning, %s!"
            in 12..16 -> "Good afternoon, %s!"
            in 17..20 -> "Good evening, %s!"
            else -> "Good night, %s!"
        }
        return String.format(template, cleanName)
    }
}
