package tech.extrabox.vibecontacts.nearby

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Deed
import tech.extrabox.vibecontacts.data.SettingsStore
import tech.extrabox.vibecontacts.data.Store
import tech.extrabox.vibecontacts.data.TrustedDevice
import tech.extrabox.vibecontacts.localsend.DEFAULT_PORT
import tech.extrabox.vibecontacts.localsend.DeviceInfo
import tech.extrabox.vibecontacts.localsend.Discovery
import tech.extrabox.vibecontacts.localsend.FileOffer
import tech.extrabox.vibecontacts.localsend.FileSink
import tech.extrabox.vibecontacts.localsend.Identity
import tech.extrabox.vibecontacts.localsend.IncomingOffer
import tech.extrabox.vibecontacts.localsend.OutgoingFile
import tech.extrabox.vibecontacts.localsend.Peer
import tech.extrabox.vibecontacts.localsend.ReceiveHost
import tech.extrabox.vibecontacts.localsend.ReceiveServer
import tech.extrabox.vibecontacts.localsend.ReceiveState
import tech.extrabox.vibecontacts.localsend.SavedFile
import tech.extrabox.vibecontacts.localsend.SendException
import tech.extrabox.vibecontacts.localsend.SendFailure
import tech.extrabox.vibecontacts.localsend.SendProgress
import tech.extrabox.vibecontacts.localsend.Sender
import tech.extrabox.vibecontacts.localsend.lanInterfaces
import tech.extrabox.vibecontacts.localsend.toPeer
import tech.extrabox.vibecontacts.vcard.Card
import tech.extrabox.vibecontacts.vcard.readCards
import tech.extrabox.vibecontacts.vcard.writeCards

enum class NearbyStatus { Off, Starting, Ready, NeedsPermission, NoNetwork, Failed }

sealed interface SendState {
    data object Waiting : SendState

    data object Sending : SendState

    data class NeedsPin(val wrong: Boolean) : SendState

    data object Done : SendState

    data class Failed(val message: String) : SendState

    val isActive: Boolean get() = this is Waiting || this is Sending
}

data class Sending(val peer: Peer, val state: SendState)

/** What goes out: a card, which has no notes in it, as a contact file or as plain text. */
class Payload(val card: Card, val asText: Boolean, val contact: Contact)

/** LocalSend for the whole app. Runs while something [hold]s it: a screen, or the service. */
@OptIn(ExperimentalCoroutinesApi::class)
class Nearby(
    private val context: Context,
    private val scope: CoroutineScope,
    private val store: Store,
    private val settings: SettingsStore,
) {
    private class Engine(val server: ReceiveServer, val discovery: Discovery, val sender: Sender)

    private var identity: Identity? = null

    private val engine = MutableStateFlow<Engine?>(null)
    private val holders = MutableStateFlow<Set<String>>(emptySet())
    private val rechecks = MutableStateFlow(0)

    private val mutableStatus = MutableStateFlow(NearbyStatus.Off)
    val status: StateFlow<NearbyStatus> = mutableStatus.asStateFlow()

    val receiving: StateFlow<ReceiveState> = engine
        .flatMapLatest { it?.server?.state ?: flowOf(ReceiveState.Idle) }
        .stateIn(scope, SharingStarted.Eagerly, ReceiveState.Idle)

    /** Other apps on this same phone are left out: nobody means to send a contact to themselves. */
    val peers: StateFlow<List<Peer>> = engine
        .flatMapLatest { it?.discovery?.peers ?: flowOf(emptyMap()) }
        .map { peers ->
            val own = lanInterfaces().map { it.second }
            peers.values.filter { it.address !in own }.sortedBy { it.alias.lowercase() }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val mutableSends = MutableStateFlow<Map<String, Sending>>(emptyMap())

    /** Transfers from this phone, by the fingerprint of the device they go to. */
    val sends: StateFlow<Map<String, Sending>> = mutableSends.asStateFlow()
    private val sendJobs = HashMap<String, Job>()

    private val mutableUnwanted = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** Names of devices that tried to send something other than a contact card. */
    val unwanted: SharedFlow<String> = mutableUnwanted.asSharedFlow()

    /** Whether a transfer is under way that should survive the app being closed. */
    val busy: StateFlow<Boolean> = combine(receiving, sends) { incoming, outgoing ->
        incoming is ReceiveState.Receiving || outgoing.values.any { it.state.isActive }
    }.stateIn(scope, SharingStarted.Eagerly, false)

    private val wifi = context.getSystemService(WifiManager::class.java)
    private val multicast = wifi.createMulticastLock("vibecontacts").apply { setReferenceCounted(false) }

    init {
        scope.launch(Dispatchers.IO) {
            combine(holders, rechecks) { holders, _ -> holders }.collect(::reconcile)
        }
        scope.launch { busy.collect { if (it) hold(TRANSFER) else release(TRANSFER) } }
        watchNetwork()
        watchScreen()
    }

    fun hold(tag: String) = holders.update { it + tag }

    fun release(tag: String) = holders.update { it - tag }

    /** Looks again after a permission or setting changed. */
    fun recheck() = rechecks.update { it + 1 }

    fun hasPermission(): Boolean {
        val internet = context.checkSelfPermission(Manifest.permission.INTERNET)
        if (internet != PackageManager.PERMISSION_GRANTED) return false
        return Build.VERSION.SDK_INT < LOCAL_NETWORK_SDK ||
            context.checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
    }

    private fun reconcile(holders: Set<String>) {
        val wanted = holders.isNotEmpty()
        var running = engine.value
        if (!wanted || !hasPermission()) {
            running?.stop()
            mutableStatus.value = if (wanted) NearbyStatus.NeedsPermission else NearbyStatus.Off
            return
        }
        // LocalSend itself only works on its usual port, and VibePhotos prefers it. This app has it
        // while it is on screen and steps aside in the background, so it is never in their way.
        val port = if (SCREEN in holders) DEFAULT_PORT else DEFAULT_PORT + 1
        if (running != null && running.server.port != port && !busy.value &&
            receiving.value == ReceiveState.Idle && isFree(port)
        ) {
            running.stop()
            running = null
        }
        if (running == null) {
            mutableStatus.value = NearbyStatus.Starting
            try {
                multicast.acquire()
                engine.value = start(port)
            } catch (_: IOException) {
                multicast.release()
                mutableStatus.value = NearbyStatus.Failed
                return
            } catch (_: SecurityException) {
                // GrapheneOS lets the user take the network permission away at any time.
                multicast.release()
                mutableStatus.value = NearbyStatus.NeedsPermission
                return
            }
        }
        mutableStatus.value =
            if (lanInterfaces().isEmpty()) NearbyStatus.NoNetwork else NearbyStatus.Ready
    }

    private fun Engine.stop() {
        engine.value = null
        discovery.stop()
        server.close()
        multicast.release()
    }

    private fun isFree(port: Int): Boolean = try {
        ServerSocket().use {
            it.reuseAddress = true
            it.bind(InetSocketAddress(port))
        }
        true
    } catch (_: IOException) {
        false
    }

    private fun start(preferred: Int): Engine {
        val identity = identity ?: Identity
            .loadOrCreate(File(context.noBackupFilesDir, "localsend.p12"))
            .also { identity = it }
        var port = preferred
        fun self() = DeviceInfo(
            alias = settings.settings.value.deviceName,
            deviceModel = Build.MODEL,
            deviceType = "mobile",
            fingerprint = identity.fingerprint,
            port = port,
        )
        val sender = Sender(identity, ::self)
        val discovery = Discovery(scope, ::self, sender)
        val host = object : ReceiveHost {
            override val info get() = self()
            override val pin get() = settings.settings.value.pin.ifEmpty { null }

            override fun acceptsWithoutAsking(provenFingerprint: String) =
                provenFingerprint in store.trusted.value

            override fun wants(file: FileOffer) = file.isCard && file.size <= MAX_CARD_BYTES

            override fun onUnwanted(sender: DeviceInfo) {
                mutableUnwanted.tryEmit(sender.toPeer(InetAddress.getLoopbackAddress(), null).alias)
            }

            override fun open(offer: IncomingOffer, file: FileOffer): FileSink = CardSink(offer, file)

            override fun onPeerRegistered(info: DeviceInfo, address: InetAddress) =
                discovery.add(info.toPeer(address, info.fingerprint))

            override fun onReceiverCancelled(address: InetAddress, sessionId: String) =
                sender.receiverCancelled(address, sessionId)
        }
        val server = ReceiveServer(identity, preferred, host)
        port = server.port
        discovery.start()
        return Engine(server, discovery, sender)
    }

    /** Looks for devices until cancelled. */
    suspend fun browse() = engine.flatMapLatest { engine ->
        flow<Unit> { engine?.discovery?.browse() }
    }.collect { }

    /** Adds a device by its address, for networks where it cannot be found by itself. */
    suspend fun connect(address: String): Peer? = withContext(Dispatchers.IO) {
        val running = engine.value ?: return@withContext null
        val host = address.trim().substringBefore(':')
        val port = address.trim().substringAfter(':', "").toIntOrNull() ?: DEFAULT_PORT
        if (!host.matches(IPV4)) return@withContext null
        try {
            running.sender.probe(InetAddress.getByName(host), port).also(running.discovery::add)
        } catch (_: IOException) {
            null
        }
    }

    // region Receiving

    /** Cards wait in the app's own storage until the user has looked at them. */
    private inner class CardSink(private val offer: IncomingOffer, private val file: FileOffer) : FileSink {
        override val output = ByteArrayOutputStream()

        override fun commit(): SavedFile {
            val content = output.toByteArray()
            if (readCards(content).isEmpty()) throw IOException("Not a contact card")
            store.keep(offer.sender.toPeer(offer.address, null).alias, content)
            return SavedFile(file.fileName, file.fileType, "")
        }

        override fun abort() = Unit
    }

    fun accept(offer: IncomingOffer, alwaysFromNowOn: Boolean = false) {
        val fingerprint = offer.provenFingerprint
        if (alwaysFromNowOn && fingerprint != null) {
            store.trust(TrustedDevice(fingerprint, offer.sender.alias))
        }
        engine.value?.server?.accept(offer.sessionId, offer.files.mapTo(HashSet()) { it.id })
    }

    fun decline(sessionId: String) {
        engine.value?.server?.decline(sessionId)
    }

    fun acceptAll(sessionId: String) {
        val offer = (receiving.value as? ReceiveState.Asking)?.offer ?: return
        if (offer.sessionId == sessionId) accept(offer)
    }

    fun dismissReceived(offer: IncomingOffer) {
        engine.value?.server?.dismiss(offer.sessionId)
        recheck()
    }

    // endregion
    // region Sending

    fun send(peer: Peer, payload: Payload, pin: String? = null) {
        val key = peer.fingerprint
        if (mutableSends.value[key]?.state?.isActive == true) return
        val running = engine.value ?: return
        fun show(state: SendState) = mutableSends.update { it + (key to Sending(peer, state)) }
        show(SendState.Waiting)
        sendJobs[key] = scope.launch {
            try {
                val file = withContext(Dispatchers.Default) { payload.toFile() }
                val result = running.sender.send(peer, listOf(file), pin) { progress ->
                    show(if (progress is SendProgress.Sending) SendState.Sending else SendState.Waiting)
                }
                // A message is answered with "nothing to transfer", which is success.
                if (result.sent == 0 && !payload.asText) {
                    show(SendState.Failed("${peer.alias} did not take the card."))
                } else {
                    show(SendState.Done)
                    store.record(payload.contact, Deed.Sent)
                }
            } catch (e: CancellationException) {
                mutableSends.update { it - key }
                throw e
            } catch (e: SendException) {
                show(
                    when (e.reason) {
                        SendFailure.PinRequired -> SendState.NeedsPin(wrong = false)
                        SendFailure.PinWrong -> SendState.NeedsPin(wrong = true)
                        else -> SendState.Failed(explain(e.reason, peer))
                    },
                )
            }
        }
    }

    private fun Payload.toFile(): OutgoingFile {
        if (asText) {
            val text = card.text
            val bytes = text.toByteArray()
            return OutgoingFile("text", "contact.txt", "text/plain", bytes.size.toLong(), preview = text) { bytes.inputStream() }
        }
        val bytes = writeCards(listOf(card))
        return OutgoingFile("card", card.fileName, CARD_TYPE, bytes.size.toLong()) { bytes.inputStream() }
    }

    private fun explain(reason: SendFailure, peer: Peer): String = when (reason) {
        SendFailure.Declined -> "${peer.alias} declined."
        SendFailure.Busy -> "${peer.alias} is busy with another transfer. Try again in a moment."
        SendFailure.TooManyAttempts -> "Too many wrong PINs. Wait a few minutes and try again."
        SendFailure.Unreachable -> "${peer.alias} did not answer. Check that it is on the same network."
        SendFailure.WrongDevice ->
            "A different device answered in place of ${peer.alias}. Nothing was sent."
        else -> "The connection to ${peer.alias} was lost before the card was sent."
    }

    fun cancelSend(fingerprint: String) {
        sendJobs[fingerprint]?.cancel()
    }

    /** Forgets finished transfers, once the user has moved on. */
    fun clearFinishedSends() {
        mutableSends.update { sends -> sends.filterValues { it.state.isActive } }
    }

    // endregion

    private fun watchNetwork() {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = changed()

            override fun onLost(network: Network) = changed()

            private fun changed() {
                engine.value?.discovery?.rejoin()
                recheck()
            }
        }
        context.getSystemService(ConnectivityManager::class.java)
            .registerNetworkCallback(request, callback)
    }

    /**
     * Hearing announcements keeps the Wi-Fi radio busier, so it stops while the screen is off.
     * Devices that already know this phone can still reach it.
     */
    private fun watchScreen() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (engine.value == null) return
                if (context.getSystemService(PowerManager::class.java).isInteractive || busy.value) {
                    multicast.acquire()
                } else {
                    multicast.release()
                }
            }
        }
        val screen = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        context.registerReceiver(receiver, screen)
    }

    companion object {
        const val LOCAL_NETWORK_SDK = 37
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        const val CARD_TYPE = "text/x-vcard"

        /** Held while the app is on screen. */
        const val SCREEN = "screen"
        private const val TRANSFER = "transfer"
        private const val MAX_CARD_BYTES = 64L * 1024 * 1024
        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
    }
}

private val CARD_TYPES = setOf("text/x-vcard", "text/vcard", "text/directory", "application/vcard")

internal val FileOffer.isCard: Boolean
    get() = fileType.substringBefore(';').trim().lowercase() in CARD_TYPES ||
        fileName.substringAfterLast('.', "").lowercase() in setOf("vcf", "vcard")
