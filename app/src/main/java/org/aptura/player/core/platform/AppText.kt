package org.aptura.player.core.platform

import android.app.Application
import android.content.Context
import android.view.View
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/**
 * The app's translated texts for code that has no composition and no `Context`: view models, formatters, messages made
 * by a player callback. Composables use `stringResource` and `pluralStringResource` instead.
 *
 * It reads the application's own resources on every call, so it answers in the language the app is in at that moment.
 * Do not keep an answer in a constant or a singleton: Android can change the language while the process lives. `domain/`
 * stays free of it (pure Kotlin); what a domain type is called is decided where it is shown.
 */
object AppText {

    private lateinit var application: Context

    /** Called first thing in `ApturaApplication.onCreate`. */
    fun init(application: Application) {
        this.application = application
    }

    fun get(@StringRes id: Int, vararg args: Any?): String =
        if (args.isEmpty()) application.resources.getString(id) else application.resources.getString(id, *args)

    /**
     * [value] as one left-to-right piece, for numbers with a Latin unit or a sign ("3.9 GB", "−200 ms"). In a language
     * written from right to left, Android would otherwise draw the unit before the number and the sign behind it.
     */
    fun leftToRight(value: String): String = if (isRightToLeft) "\u2066$value\u2069" else value

    private val isRightToLeft: Boolean
        get() = ::application.isInitialized &&
            application.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

    /** The wording for [quantity] things. The number itself is shown only if it is also one of [args]. */
    fun count(@PluralsRes id: Int, quantity: Int, vararg args: Any?): String =
        application.resources.getQuantityString(id, quantity, *args)
}
