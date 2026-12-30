@file:Suppress("FunctionName")

package dev.pyrlyn.deskpair.agent.desktop

import dev.pyrlyn.deskpair.protocol.StreamPause
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.FileDescriptor
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.util.UUID
import java.util.concurrent.CompletableFuture

private const val BUS_NAME = "org.freedesktop.portal.Desktop"
private const val OBJECT_PATH = "/org/freedesktop/portal/desktop"
private const val DEVICE_KEYBOARD_AND_POINTER = 3
private const val SOURCE_MONITOR = 1
private const val CURSOR_IN_PICTURE = 2

private typealias Options = Map<String, @JvmSuppressWildcards Variant<*>>

@DBusInterfaceName("org.freedesktop.portal.RemoteDesktop")
internal interface RemoteDesktopPortal : DBusInterface {
    fun CreateSession(options: Options): DBusPath
    fun SelectDevices(session: DBusPath, options: Options): DBusPath
    fun Start(session: DBusPath, parentWindow: String, options: Options): DBusPath
    fun NotifyPointerMotionAbsolute(session: DBusPath, options: Options, stream: UInt32, x: Double, y: Double)
    fun NotifyPointerButton(session: DBusPath, options: Options, button: Int, state: UInt32)
    fun NotifyPointerAxis(session: DBusPath, options: Options, dx: Double, dy: Double)
    fun NotifyKeyboardKeycode(session: DBusPath, options: Options, keycode: Int, state: UInt32)
}

@DBusInterfaceName("org.freedesktop.portal.ScreenCast")
internal interface ScreenCastPortal : DBusInterface {
    fun CreateSession(options: Options): DBusPath
    fun SelectSources(session: DBusPath, options: Options): DBusPath
    fun Start(session: DBusPath, parentWindow: String, options: Options): DBusPath
    fun OpenPipeWireRemote(session: DBusPath, options: Options): FileDescriptor
}

@DBusInterfaceName("org.freedesktop.portal.Request")
internal interface PortalRequest : DBusInterface {
    fun Close()

    class Response(path: String, val response: UInt32, val results: Options) : DBusSignal(path, response, results)
}

@DBusInterfaceName("org.freedesktop.portal.Session")
internal interface PortalSessionObject : DBusInterface {
    fun Close()

    class Closed(path: String, val details: Options) : DBusSignal(path, details)
}

/**
 * One consent of the person at the computer: the desktop asks which screen to share, and the answer
 * lasts until [close]. It is never stored, so nobody can be watched later without being asked again.
 */
internal class PortalSession private constructor(private val bus: DBusConnection) : AutoCloseable {
    private val screenCast = bus.getRemoteObject(BUS_NAME, OBJECT_PATH, ScreenCastPortal::class.java)

    /** Null when input would be refused: the desktop has no such portal, or the person said no. */
    @Volatile
    private var remoteDesktop: RemoteDesktopPortal? = bus.getRemoteObject(BUS_NAME, OBJECT_PATH, RemoteDesktopPortal::class.java)
    private lateinit var session: DBusPath

    /** False when the desktop has no remote input or the person left it off in the dialog. */
    val takesInput: Boolean get() = remoteDesktop != null

    /** The PipeWire node with the picture, and its size in the units pointer positions use. */
    var node: UInt32 = UInt32(0)
        private set
    var size: Pair<Int, Int>? = null
        private set

    @Volatile
    var closedBySystem: Boolean = false
        private set

    private fun start() {
        val token = mapOf("session_handle_token" to Variant(newToken()))
        val created = try {
            request { remoteDesktop!!.CreateSession(it + token) }
        } catch (e: DBusExecutionException) {
            System.err.println("DeskPair: this desktop does not take remote input, so it can only be viewed: ${e.message}")
            remoteDesktop = null
            request { screenCast.CreateSession(it + token) }
        }
        session = DBusPath(created.getValue("session_handle").value.toString())
        bus.addSigHandler(PortalSessionObject.Closed::class.java) { if (it.path == session.path) closedBySystem = true }
        remoteDesktop?.let { r ->
            request { r.SelectDevices(session, it + ("types" to Variant(UInt32(DEVICE_KEYBOARD_AND_POINTER.toLong())))) }
        }
        request {
            screenCast.SelectSources(
                session,
                it + mapOf(
                    "types" to Variant(UInt32(SOURCE_MONITOR.toLong())),
                    "multiple" to Variant(false),
                    "cursor_mode" to Variant(UInt32(CURSOR_IN_PICTURE.toLong())),
                ),
            )
        }
        val started = request { options -> remoteDesktop?.Start(session, "", options) ?: screenCast.Start(session, "", options) }
        if ((started["devices"]?.value as? UInt32)?.toInt() == 0) remoteDesktop = null
        val stream = (started["streams"]?.value as? List<*>)?.firstOrNull()?.let(::fields)
            ?: throw CaptureStopped(StreamPause.PERMISSION_DENIED, retry = false, "no screen was chosen")
        node = stream[0] as UInt32
        val properties = stream[1] as Map<*, *>
        size = (properties["size"] as? Variant<*>)?.value?.let(::fields)?.let { (w, h) -> w as Int to h as Int }
    }

    /** A descriptor of this process; the caller closes it. */
    fun openPipeWire(): Int = screenCast.OpenPipeWireRemote(session, emptyMap()).intFileDescriptor

    fun move(x: Double, y: Double) {
        remoteDesktop?.NotifyPointerMotionAbsolute(session, emptyMap(), node, x, y)
    }

    fun button(evdev: Int, pressed: Boolean) {
        remoteDesktop?.NotifyPointerButton(session, emptyMap(), evdev, state(pressed))
    }

    fun scroll(dx: Double, dy: Double) {
        remoteDesktop?.NotifyPointerAxis(session, emptyMap(), dx, dy)
    }

    fun key(evdev: Int, pressed: Boolean) {
        remoteDesktop?.NotifyKeyboardKeycode(session, emptyMap(), evdev, state(pressed))
    }

    /** Leaving the bus ends the session too, but only this makes the desktop's own indicator go at once. */
    override fun close() {
        try {
            if (::session.isInitialized && !closedBySystem) {
                bus.getRemoteObject(BUS_NAME, session.path, PortalSessionObject::class.java).Close()
            }
        } catch (_: DBusException) {
        } catch (_: DBusExecutionException) {
        }
        bus.disconnect()
    }

    /**
     * Portal calls answer with a signal on a request object, after any dialog. The object's path is
     * known beforehand, so the handler is in place before the answer can arrive.
     */
    private fun request(call: (Options) -> DBusPath): Options {
        val token = newToken()
        val sender = bus.uniqueName.removePrefix(":").replace('.', '_')
        val path = "$OBJECT_PATH/request/$sender/$token"
        val answer = CompletableFuture<PortalRequest.Response>()
        val handler = bus.addSigHandler(PortalRequest.Response::class.java) { if (it.path == path) answer.complete(it) }
        try {
            call(mapOf("handle_token" to Variant(token)))
            // No time limit: the dialog waits for a person. Ending the session interrupts this thread.
            val response = answer.get()
            if (response.response.toInt() != 0) {
                // Asking again by itself would put the dialog back in the face of someone who said no.
                throw CaptureStopped(StreamPause.PERMISSION_DENIED, retry = false, "the request to share the screen was declined")
            }
            return response.results
        } finally {
            handler.close()
        }
    }

    companion object {
        fun open(): PortalSession {
            val opened = PortalSession(DBusConnectionBuilder.forSessionBus().withShared(false).build())
            try {
                opened.start()
            } catch (t: Throwable) {
                // An interrupted thread cannot say goodbye on the bus, and the dialog would stay open.
                val interrupted = Thread.interrupted()
                opened.close()
                if (interrupted) Thread.currentThread().interrupt()
                throw t
            }
            return opened
        }

        private fun newToken() = "deskpair_" + UUID.randomUUID().toString().replace("-", "")

        private fun state(pressed: Boolean) = UInt32(if (pressed) 1 else 0)

        /** D-Bus structs inside a variant arrive as arrays or lists, depending on their nesting. */
        private fun fields(struct: Any): List<Any?>? = when (struct) {
            is Array<*> -> struct.toList()
            is List<*> -> struct
            else -> null
        }
    }
}
