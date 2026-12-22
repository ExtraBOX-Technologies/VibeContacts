package tech.extrabox.vibecontacts

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.extrabox.vibecontacts.birthday.BirthdayWidget
import tech.extrabox.vibecontacts.birthday.Reminders
import tech.extrabox.vibecontacts.data.People
import tech.extrabox.vibecontacts.data.PhotoFinder
import tech.extrabox.vibecontacts.data.Phonebook
import tech.extrabox.vibecontacts.data.SettingsStore
import tech.extrabox.vibecontacts.data.Store
import tech.extrabox.vibecontacts.localsend.ReceiveState
import tech.extrabox.vibecontacts.nearby.Nearby
import tech.extrabox.vibecontacts.nearby.NearbyService
import tech.extrabox.vibecontacts.nearby.Notices

val Context.app: App get() = applicationContext as App

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings by lazy { SettingsStore(this) }
    val store by lazy { Store(this, scope) }
    val phonebook by lazy { Phonebook(this, scope) }
    val people by lazy { People(phonebook, store, settings, scope) }
    val photos by lazy { PhotoFinder(this, phonebook, people, scope) }
    val nearby by lazy { Nearby(this, scope, store, settings) }
    val notices by lazy { Notices(this) }
    val reminders by lazy { Reminders(this) }

    private val visibleScreens = MutableStateFlow(0)

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) = visibleScreens.update { it + 1 }

            override fun onActivityStopped(activity: Activity) = visibleScreens.update { it - 1 }

            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit

            override fun onActivityResumed(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        scope.launch {
            visibleScreens.map { it > 0 }.distinctUntilChanged().collect { visible ->
                if (visible) {
                    nearby.hold(Nearby.SCREEN)
                } else {
                    nearby.release(Nearby.SCREEN)
                    people.finishDeleting()
                }
            }
        }
        NearbyService.keepInStep(this, scope)
        // On screen, a sheet asks. Otherwise a notification does.
        scope.launch {
            combine(nearby.receiving, visibleScreens) { state, visible -> state to (visible > 0) }
                .collect { (state, visible) -> notify(state, visible) }
        }
        reminders.plan()
        keepWidgetFresh()
    }

    @OptIn(FlowPreview::class)
    private fun keepWidgetFresh() = scope.launch(Dispatchers.Default) {
        people.everyone.filter { it.loaded }
            .map { everyone -> everyone.people.filter { it.contact.birthday != null }.map { it.contact } }
            .distinctUntilChanged()
            .debounce(WIDGET_DELAY_MS)
            .collect { BirthdayWidget.update(this@App) }
    }

    private fun notify(state: ReceiveState, visible: Boolean) {
        if (visible || state !is ReceiveState.Asking) notices.withdrawOffer()
        if (visible) return
        when (state) {
            is ReceiveState.Asking -> notices.offer(state.offer)
            is ReceiveState.Finished -> {
                if (state.saved.isNotEmpty()) notices.arrived(state.offer.sender.alias)
                nearby.dismissReceived(state.offer)
            }
            is ReceiveState.Message -> notices.message(state.offer.sender.alias, state.text)
            else -> Unit
        }
    }

    private companion object {
        const val WIDGET_DELAY_MS = 1_000L
    }
}
