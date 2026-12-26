package id.nexchat.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.RemoteInput
import android.os.Build

class NexchatReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val service = Intent(context, BluetoothKeepAliveService::class.java).apply {
            action = BluetoothKeepAliveService.ACTION_REPLY
            intent.getStringExtra(BluetoothKeepAliveService.EXTRA_PEER)?.let {
                putExtra(BluetoothKeepAliveService.EXTRA_PEER, it)
            }
            RemoteInput.addResultsToIntent(
                arrayOf(RemoteInput.Builder(BluetoothKeepAliveService.KEY_REPLY).build()),
                this,
                results
            )
        }
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service) else context.startService(service)
    }
}
