package com.hereliesaz.extrusionextraction

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Keeps the process alive while a reconstruction runs, so leaving the app does not kill an hour of work.
 * The reconstruction itself stays in the app's own coroutines; this service only holds the process priority and shows
 * the one quiet notification that Android requires for that. It is started when work begins and stopped when it ends.
 */
class GenerationService:Service() {
    override fun onBind(intent:Intent?):IBinder?=null

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Reconstruction",NotificationManager.IMPORTANCE_LOW))
        val open=android.app.PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),android.app.PendingIntent.FLAG_IMMUTABLE)
        val notification=Notification.Builder(this,CHANNEL).setSmallIcon(applicationInfo.icon).setContentTitle("Extrusion")
            .setContentText("Building the model").setOngoing(true).setContentIntent(open).build()
        // The typed overload exists from API 29; minSdk is 28, where the service type comes from the manifest.
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q) startForeground(ID,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID,notification)
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL="reconstruction"
        private const val ID=1

        /** Start or stop the keep-alive. Never throws: a refused start (background restrictions) only costs the keep-alive. */
        fun keepAlive(context:Context,working:Boolean) {
            val intent=Intent(context,GenerationService::class.java)
            try { if(working) context.startForegroundService(intent) else context.stopService(intent) }
            catch(e:RuntimeException) { /* the work continues while the app is visible */ }
        }
    }
}
