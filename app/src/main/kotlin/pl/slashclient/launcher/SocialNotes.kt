package pl.slashclient.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri

/** Android's notifications about messages and invitations, as long as the launcher runs; and word to Social that the network is back. */
class SocialNotes(private val app: Context, social: Social) {
    private val notes = app.getSystemService(NotificationManager::class.java)

    init {
        notes.createNotificationChannel(NotificationChannel("chat", t("Wiadomości i zaproszenia", "Messages and invitations"), NotificationManager.IMPORTANCE_HIGH))
        social.onNews = { if (Settings(app).chatNotes && social.state.value.status != "busy" && !social.quiet()) show(it) }
        social.onFriend = { if (Settings(app).friendNotes && social.state.value.status != "busy" && !social.quiet()) show(it, "play:" + it.chat) }
        social.onRead = { notes.cancel(it, 1) }
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            private var last: Network? = null

            override fun onAvailable(network: Network) {
                if (last != null && last != network) social.moved() else social.hurry()
                last = network
            }
        })
    }

    private fun show(n: Ping, tag: String = n.chat) {
        val open = if (n.chat == GAME) Intent(app, GameActivity::class.java)
        else if (n.chat.startsWith(BUG)) Intent(Intent.ACTION_VIEW, Uri.parse("${Social.address(app)}/zgloszenia/${n.chat.removePrefix(BUG)}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        else Intent(app, MainActivity::class.java).putExtra("chat", n.chat).putExtra("group", n.group)
        notes.notify(
            tag, 1,
            // on a locked phone Android hides the text, unless the player lets it show
            Notification.Builder(app, "chat").setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle(n.title).setContentText(n.text)
                .setStyle(Notification.BigTextStyle().bigText(n.text)).setCategory(Notification.CATEGORY_MESSAGE).setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(app, n.chat.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build(),
        )
    }

    companion object {
        /** Stands for a conversation in a notification the game asked for. */
        const val GAME = "game"

        /** Before a bug report's number, in place of a conversation. */
        const val BUG = "bug:"
    }
}
