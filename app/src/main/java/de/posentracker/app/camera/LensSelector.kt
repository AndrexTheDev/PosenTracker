package de.posentracker.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector

/** One physical camera module (ultra-wide / wide / tele). */
data class LensInfo(
    /** Stable key: "facing_focalMm" (physical cameras have no stable CameraX id). */
    val lensId: String,
    val label: String,
    val focalLengthMm: Float,
    val isTele: Boolean,
    val isUltraWide: Boolean,
    val facing: Int,
)

/**
 * Enumerates *physical* camera modules via Camera2 and builds CameraX
 * selectors that lock onto a specific lens.
 *
 * Why not just setZoomRatio()? CameraX zoom does not reliably switch to a
 * dedicated physical tele lens across OEMs. Locking the lens via
 * [CameraSelector.Builder.addCameraFilter] guarantees the tele module is
 * used for distant floats (with an "Auto" fallback for low light).
 */
// Camera2CameraInfo is @ExperimentalCamera2Interop; Kotlin @OptIn is present
// at the use site in matches(). AGP 8.5 lint does not recognize Kotlin @OptIn
// for this Java-defined opt-in API — targeted suppression (see also
// CameraPipelineManager).
@SuppressLint("UnsafeOptInUsageError")
object LensSelector {

    fun enumerate(context: Context): List<LensInfo> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return emptyList()
        val result = mutableListOf<LensInfo>()
        val ids = try {
            manager.cameraIdList
        } catch (_: Exception) {
            return emptyList()
        }
        for (id in ids) {
            val chars = try {
                manager.getCameraCharacteristics(id)
            } catch (_: Exception) {
                continue
            }
            val physicalIds: Set<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    chars.physicalCameraIds
                } catch (_: Exception) {
                    emptySet()
                }
            } else {
                emptySet()
            }
            if (physicalIds.isNotEmpty()) {
                for (pid in physicalIds) {
                    val pChars = try {
                        manager.getCameraCharacteristics(pid)
                    } catch (_: Exception) {
                        continue
                    }
                    result += lensInfo(pChars, pid)
                }
            } else {
                result += lensInfo(chars, id)
            }
        }
        // De-duplicate by focal length + facing, longest focal first.
        return result
            .distinctBy { it.lensId }
            .sortedWith(compareByDescending<LensInfo> { it.focalLengthMm })
    }

    private fun lensInfo(chars: android.hardware.camera2.CameraCharacteristics, rawId: String): LensInfo {
        val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?: floatArrayOf(24f)
        val focal = focals.maxOrNull() ?: 24f
        val facing = chars.get(CameraCharacteristics.LENS_FACING)
            ?: CameraCharacteristics.LENS_FACING_BACK
        val isTele = focal >= 40f
        val isUltraWide = focal < 20f
        val kind = when {
            isTele -> "Tele"
            isUltraWide -> "Ultraweit"
            else -> "Weitwinkel"
        }
        return LensInfo(
            lensId = "$facing-$focal",
            label = "$kind ${focal.toInt()} mm",
            focalLengthMm = focal,
            isTele = isTele,
            isUltraWide = isUltraWide,
            facing = facing,
        )
    }

    /** CameraX selector that only offers the given physical lens. */
    fun selectorFor(lens: LensInfo): CameraSelector {
        return CameraSelector.Builder()
            .addCameraFilter { infos ->
                infos.filter { info -> matches(info, lens) }
            }
            .build()
    }

    /** Default selector: back camera, any lens (auto zoom). */
    fun defaultSelector(): CameraSelector =
        CameraSelector.DEFAULT_BACK_CAMERA

    @OptIn(ExperimentalCamera2Interop::class)
    private fun matches(info: CameraInfo, lens: LensInfo): Boolean {
        val cam2 = info as? Camera2CameraInfo ?: return false
        val focals = try {
            cam2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        } catch (_: Exception) {
            return false
        }
        val facing = try {
            cam2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
        } catch (_: Exception) {
            return false
        }
        val hasLensFocal = focals?.any { kotlin.math.abs(it - lens.focalLengthMm) < 0.5f } == true
        return facing == lens.facing && hasLensFocal
    }
}
