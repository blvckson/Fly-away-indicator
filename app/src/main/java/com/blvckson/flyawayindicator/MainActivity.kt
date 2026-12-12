package com.blvckson.flyawayindicator

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.provider.Settings
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.PopupMenu
import android.widget.TextView

class MainActivity : Activity() {
    companion object {
        private const val CAPTURE=501
        private const val MENU_REAL_VIDEO_REPLAY=99001
    }

    private lateinit var status:TextView
    private lateinit var statement:TextView
    private lateinit var rounds:TextView

    private val receiver=object:BroadcastReceiver(){
        override fun onReceive(context:Context?,intent:Intent?){
            status.text=intent?.getStringExtra(ScreenMonitorService.EXTRA_STATUS) ?: status.text
            statement.text=intent?.getStringExtra(ScreenMonitorService.EXTRA_STATEMENT) ?: ""
            rounds.text="Recorded rounds: ${intent?.getIntExtra(ScreenMonitorService.EXTRA_ROUNDS,0) ?: 0}"
        }
    }

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        status=findViewById(R.id.status)
        statement=findViewById(R.id.statement)
        rounds=findViewById(R.id.rounds)

        findViewById<Button>(R.id.start).setOnClickListener{requestMonitoring()}
        findViewById<Button>(R.id.stop).setOnClickListener{stopMonitoring()}
        findViewById<Button>(R.id.analysis).setOnClickListener{refreshRounds()}
        findViewById<View>(R.id.more).setOnClickListener{showMore(it)}
        refreshRounds()
    }

    private fun showMore(anchor:View){
        val popup=PopupMenu(this,anchor)
        popup.menuInflater.inflate(R.menu.main_menu,popup.menu)
        val isDebugBuild =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebugBuild) {
            popup.menu.add(0, MENU_REAL_VIDEO_REPLAY, 100, "Replay real Aviator video")
        }
        popup.setOnMenuItemClickListener{item:MenuItem->
            when(item.itemId){
                R.id.menu_start -> { requestMonitoring(); true }
                R.id.menu_stop -> { stopMonitoring(); true }
                R.id.menu_analysis -> { refreshRounds(); status.text="Recorded rounds / analysis refreshed."; true }
                R.id.menu_statement -> { showStatement(); true }
                R.id.menu_refresh -> { refreshRounds(); true }
                MENU_REAL_VIDEO_REPLAY -> {
                    startActivity(
                        Intent().setClassName(
                            packageName, "$packageName.AviatorVideoReplayActivity"
                        )
                    )
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun stopMonitoring(){
        stopService(Intent(this,ScreenMonitorService::class.java))
        status.text="Monitor stopped."
        refreshRounds()
    }

    private fun requestMonitoring(){
        if(!OverlayPermissionChecker.canDraw(this)){
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            status.text="Allow overlay permission, then press START MONITOR again."
            return
        }
        val pm=getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(pm.createScreenCaptureIntent(),CAPTURE)
    }

    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=CAPTURE)return
        if(data==null){
            status.text="Screen capture permission was not received."
            return
        }
        val service=Intent(this,ScreenMonitorService::class.java)
            .putExtra("resultCode",resultCode)
            .putExtra("data",data)
        // Android 8+ restricts background service starts. Launch as a foreground
        // service so the draggable monitor remains alive when Aviator takes focus.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            startForegroundService(service)
        } else {
            startService(service)
        }
        status.text="Monitor active — waiting for the live game screen."
    }

    private fun showStatement(){
        AlertDialog.Builder(this)
            .setTitle("Statement")
            .setMessage(statement.text)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun refreshRounds(){
        val all=RoundRecordStore(this).all()
        rounds.text="Recorded rounds: ${all.size}"
        if(all.isEmpty()){
            statement.text="Statement Area: waiting for recorded rounds."
            return
        }
        val recent=all.takeLast(8).asReversed().joinToString("\n"){r->
            "Round ${r.round}: ${if(r.endingMultiplier.isBlank()) "end multiplier not read" else r.endingMultiplier} | Difference ${"%.0f".format(r.difference)}%"
        }
        statement.text="Statement Area\n$recent"
    }

    override fun onResume(){
        super.onResume()
        registerReceiver(receiver,IntentFilter(ScreenMonitorService.ACTION_STATUS))
        refreshRounds()
    }

    override fun onPause(){
        unregisterReceiver(receiver)
        super.onPause()
    }
}
