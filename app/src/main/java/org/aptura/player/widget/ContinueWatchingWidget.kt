package org.aptura.player.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.aptura.player.MainActivity
import org.aptura.player.R
import org.aptura.player.core.diagnostics.ApturaErrorHandler
import org.aptura.player.core.diagnostics.EventCode
import org.aptura.player.data.database.ApturaDatabase
import org.aptura.player.data.database.MediaItemDao
import org.aptura.player.data.database.toDomainMediaItem
import org.aptura.player.data.repository.MediaRepositoryImpl
import org.aptura.player.data.settings.ApturaSettingsRepository
import org.aptura.player.domain.model.DomainMediaItem
import org.aptura.player.domain.model.cleanDisplayTitle
import org.aptura.player.ui.library.continueWatching

/** The home screen widget: the video that was playing last, one tap from going on (launch audit ADD-09). */
class ContinueWatchingWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        ContinueWatchingWidgets.refresh(context) { pending?.finish() }
    }

    override fun onDisabled(context: Context) = ContinueWatchingWidgets.stop()
}

/** What the widget says. The title is there only when Screen security is off: the home screen is open to anyone. */
internal data class ContinueWatchingState(val title: String?, val percent: Int?) {
    companion object {
        /** In steps, so a video that plays does not redraw the widget all the time. */
        private const val STEP = 5

        val PRIVATE = ContinueWatchingState(title = null, percent = null)

        fun of(video: DomainMediaItem?, screenSecurity: Boolean): ContinueWatchingState = when {
            video == null || screenSecurity || video.durationMs <= 0L -> PRIVATE
            else -> ContinueWatchingState(
                title = cleanDisplayTitle(video.title),
                percent = (video.playbackPositionMs * 100 / video.durationMs).toInt().coerceIn(0, 100) / STEP * STEP
            )
        }
    }
}

/** The video "Continue watching" goes on with: the first of the library's row of that name. */
internal fun MediaItemDao.observeVideoToContinue(): Flow<DomainMediaItem?> =
    observeStartedVideos(MediaRepositoryImpl.EXTERNAL_FOLDER_PATH)
        .map { rows -> rows.map { it.toDomainMediaItem() }.continueWatching(limit = 1).firstOrNull() }

/** Keeps the widgets on the home screen true. Without any, it does nothing. */
object ContinueWatchingWidgets {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + ApturaErrorHandler.create("continue_watching_widget", EventCode.EV_006)
    )
    private var following: Job? = null

    /** Asking the system for the widgets is a call to another process, so the app's start does not wait for it. */
    fun onProcessStart(context: Context) {
        scope.launch { follow(context) }
    }

    /** Follows the library for as long as the process lives. Nothing in it can change while the process is gone. */
    @Synchronized
    private fun follow(context: Context) {
        val app = context.applicationContext
        if (following?.isActive == true || widgetIds(app).isEmpty()) return
        following = scope.launch { states(app).collect { show(app, it) } }
    }

    fun refresh(context: Context, onDone: () -> Unit) {
        val app = context.applicationContext
        scope.launch { show(app, states(app).first()) }.invokeOnCompletion {
            follow(app)
            onDone()
        }
    }

    @Synchronized
    fun stop() {
        following?.cancel()
        following = null
    }

    private fun states(context: Context): Flow<ContinueWatchingState> = combine(
        ApturaDatabase.getInstance(context).mediaItemDao().observeVideoToContinue(),
        ApturaSettingsRepository(context).settingsFlow.map { it.isPrivateMode }.distinctUntilChanged()
    ) { video, screenSecurity -> ContinueWatchingState.of(video, screenSecurity) }.distinctUntilChanged()

    private fun widgetIds(context: Context): IntArray =
        AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, ContinueWatchingWidget::class.java)) ?: IntArray(0)

    private fun show(context: Context, state: ContinueWatchingState) {
        AppWidgetManager.getInstance(context)
            ?.updateAppWidget(ComponentName(context, ContinueWatchingWidget::class.java), viewsFor(context, state))
    }

    internal fun viewsFor(context: Context, state: ContinueWatchingState): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_continue_watching).apply {
            setTextViewText(R.id.widget_title, state.title.orEmpty())
            setViewVisibility(R.id.widget_title, if (state.title == null) View.GONE else View.VISIBLE)
            setProgressBar(R.id.widget_progress, 100, state.percent ?: 0, false)
            setViewVisibility(R.id.widget_progress, if (state.percent == null) View.GONE else View.VISIBLE)
            setOnClickPendingIntent(
                R.id.widget_root,
                PendingIntent.getActivity(
                    context,
                    0,
                    MainActivity.continueWatchingIntent(context),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        }
}
