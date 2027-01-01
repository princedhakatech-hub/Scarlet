package dev.scarlet.shell

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick-Settings Tile #1: Launch Scarlet Shell instantly. */
class ScarletShellTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Scarlet Shell"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        launchTileActivity(intent)
    }

    private fun launchTileActivity(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

/** Quick-Settings Tile #2: Engage Scarlet Lock Screen immediately. */
class ScarletLockTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val locked = runCatching { ScarletPrefs(this).isLocked }.getOrDefault(false)
        qsTile?.apply {
            state = if (locked) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "Scarlet Lock"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        runCatching { ScarletPrefs(this).isLocked = true }
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this, 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

/** Quick-Settings Tile #3: Toggle rear camera flashlight directly. */
class ScarletTorchTileService : TileService() {
    @Volatile private var torchOn = false

    private fun findBackFlashId(cm: CameraManager): String? = runCatching {
        cm.cameraIdList.firstOrNull { id ->
            val ch = cm.getCameraCharacteristics(id)
            ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
    }.getOrNull()

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (torchOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "Scarlet Torch"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val cm = getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val id = findBackFlashId(cm) ?: return
        val next = !torchOn
        runCatching {
            cm.setTorchMode(id, next)
            torchOn = next
        }
        qsTile?.apply {
            state = if (torchOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "Scarlet Torch"
            updateTile()
        }
    }
}
