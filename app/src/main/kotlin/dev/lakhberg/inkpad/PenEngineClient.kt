package dev.lakhberg.inkpad

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.Log

/**
 * Client for Xiaomi's pen service (`com.xiaomi.touchservice` PencilEngineManagerService), the channel that delivers
 * Focus Pen Pro gestures to apps like Notewise. Private Xiaomi AIDL, hand-written proxy (no AIDL tooling needed):
 *   IPencilEngine  (descriptor ...pencilengine.IPencilEngine):  1 registerListener(cb), 2 unregisterListener(),
 *                                                               3 triggerFunction(int,int)->int, 4 registerListenerByPackageName(cb, pkg)
 *   IPencilEngineCallback (client implements):                  1 onChange(int, int, int)
 * Everything fails soft: if the service is missing/unsupported, the app just keeps working without pen gestures.
 */
class PenEngineClient(private val ctx: Context, private val onChange: (Int, Int, Int) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var engine: IBinder? = null
    private var bound = false

    private val callback = object : Binder() {
        init { attachInterface(null, CALLBACK) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != 1) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK)
            val a = data.readInt(); val b = data.readInt(); val c = data.readInt()
            Log.d(TAG, "onChange($a, $b, $c)")
            main.post { onChange(a, b, c) }
            reply?.writeNoException()
            return true
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName, b: IBinder) {
            engine = b
            // 4 = registerListenerByPackageName(cb, pkg); the service keeps the package per client.
            Log.d(TAG, "registerListenerByPackageName -> ${call(4) { it.writeStrongBinder(callback); it.writeString(ctx.packageName) }}")
            // 3 = triggerFunction(feature, on): feature 0 color picker, 1 pen posture, 2 touch film (the gestures).
            Log.d(TAG, "enable touch film -> ${call(3, { it.writeInt(2); it.writeInt(1) }) { it.readInt() }}")
        }
        override fun onServiceDisconnected(n: ComponentName) { engine = null }
    }

    /** Returns the read result (true for calls without one), or null when the call failed. */
    private fun <T> call(code: Int, write: (Parcel) -> Unit = {}, read: (Parcel) -> T): T? {
        val b = engine ?: return null
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(ENGINE); write(data)
            b.transact(code, data, reply, 0); reply.readException(); read(reply)
        } catch (e: Exception) { Log.d(TAG, "call $code failed: $e"); null }
        finally { data.recycle(); reply.recycle() }
    }

    private fun call(code: Int, write: (Parcel) -> Unit = {}) = call(code, write) { true } ?: false

    fun start() {
        if (bound) return
        val i = Intent().setComponent(ComponentName("com.xiaomi.touchservice", "com.xiaomi.touchservice.pencilengine.PencilEngineManagerService"))
        bound = try { ctx.bindService(i, conn, Context.BIND_AUTO_CREATE) } catch (e: SecurityException) { false }
        Log.d(TAG, "bindService -> $bound")
    }

    fun stop() {
        if (!bound) return
        call(3, { it.writeInt(2); it.writeInt(0) }) { it.readInt() } // switch gestures off again
        call(2) // one listener per process on the service side: always hand it back
        ctx.unbindService(conn); bound = false; engine = null
    }

    private companion object {
        const val TAG = "InkPadPen"
        const val ENGINE = "com.xiaomi.touchservice.pencilengine.IPencilEngine"
        const val CALLBACK = "com.xiaomi.touchservice.pencilengine.IPencilEngineCallback"
    }
}
