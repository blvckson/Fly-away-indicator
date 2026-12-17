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
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Toast
import android.widget.PopupMenu
import android.widget.TextView

class MainActivity : Activity() {
    companion object {
        private const val CAPTURE=501
        private const val MENU_REAL_VIDEO_REPLAY=99001
        private const val MENU_AUTO_CASHOUT_SETTINGS=99002
    }

    private lateinit var status:TextView
    private lateinit var statement:TextView
    private lateinit var rounds:TextView

    private val receiver=object:BroadcastReceiver(){
        override fun onReceive(context:Context?,intent:Intent?){
            status.text=intent?.getStringExtra(ScreenMonitorService.EXTRA_STATUS) ?: status.text
            if (intent?.action == AutoCashoutContract.ACTION_STATUS) {
                status.text = intent.getStringExtra(AutoCashoutContract.EXTRA_STATUS) ?: "Auto cash-out update."
                return
            }
            statement.text=intent?.getStringExtra(ScreenMonitorService.EXTRA_STATEMENT) ?: ""
            rounds.text="Recorded rounds: ${intent?.getIntExtra(ScreenMonitorService.EXTRA_ROUNDS,0) ?: 0}"
        }
    }

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<TextView>(R.id.title).text =
            if (BuildConfig.AUTO_CASHOUT_EDITION) "Indicator + Auto Cash-Out" else "Fly Away Indicator"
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
        if (BuildConfig.AUTO_CASHOUT_EDITION) {
            popup.menu.add(0, MENU_AUTO_CASHOUT_SETTINGS, 0, "Auto Cash-Out settings")
        }
        if (isDebugBuild) {
            popup.menu.add(0, MENU_REAL_VIDEO_REPLAY, 100, "Real Aviator video emulator")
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
                            packageName, "com.blvckson.flyawayindicator.AviatorVideoReplayActivity"
                        )
                    )
                    true
                }
                MENU_AUTO_CASHOUT_SETTINGS -> { showAutoCashoutSettings(); true }
                else -> false
            }
        }
        popup.show()
    }

    private fun showAutoCashoutSettings(){
        if (!BuildConfig.AUTO_CASHOUT_EDITION) return
        val prefs=getSharedPreferences(AutoCashoutContract.PREFS_NAME, MODE_PRIVATE)
        val arm=CheckBox(this).apply {
            text="Arm automatic cash-out after an indicator warning"
            isChecked=prefs.getBoolean(AutoCashoutContract.PREF_ARMED,false)
        }
        val details=TextView(this).apply {
            text="The controller only activates a visible, enabled control labelled CASH OUT in the active game window. It will not place bets and will not use blind screen coordinates. The game may not expose its button to Android accessibility, and a tap does not guarantee that the game server accepted the cash-out."
            setPadding(0,16,0,0)
        }
        val content=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(40,16,40,0)
            addView(arm)
            addView(details)
        }
        AlertDialog.Builder(this)
            .setTitle("Auto Cash-Out")
            .setView(content)
            .setPositiveButton("Save"){_,_->
                val armed=arm.isChecked
                prefs.edit().putBoolean(AutoCashoutContract.PREF_ARMED,armed).apply()
                status.text=when {
                    !armed -> "Auto cash-out is disarmed."
                    isAutoCashoutAccessibilityEnabled() -> "Auto cash-out armed. It will respond only to a detected CASH OUT control after a warning."
                    else -> "Armed, but the Accessibility controller is not enabled. Open Android Accessibility settings to enable it."
                }
                Toast.makeText(this,status.text,Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("Accessibility settings"){_,_->
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNegativeButton("Cancel",null)
            .show()
    }

    private fun isAutoCashoutAccessibilityEnabled():Boolean{
        val expected=ComponentName(packageName, "com.blvckson.flyawayindicator.AutoCashoutAccessibilityService")
        val enabled=Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { ComponentName.unflattenFromString(it)==expected }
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
        val filter=IntentFilter().apply {
            addAction(ScreenMonitorService.ACTION_STATUS)
            if (BuildConfig.AUTO_CASHOUT_EDITION) addAction(AutoCashoutContract.ACTION_STATUS)
        }
        registerReceiver(receiver,filter)
        refreshRounds()
    }

    override fun onPause(){
        unregisterReceiver(receiver)
        super.onPause()
    }
}
