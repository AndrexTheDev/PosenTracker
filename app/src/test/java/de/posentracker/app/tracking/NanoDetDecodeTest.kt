package de.posentracker.app.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NanoDetDecodeTest {

    private val rowLen = 33 // 1 class + 4 sides * (7+1) bins

    /** Zero tensor with one hot anchor: score + one-hot distance bins per side. */
    private fun tensorWithAnchor(
        anchorIndex: Int,
        score: Float,
        bins: IntArray = intArrayOf(2, 1, 2, 3)
    ): FloatArray {
        val out = FloatArray(NanoDetDecode.expectedOutputLength())
        val base = anchorIndex * rowLen
        out[base] = score
        for (side in 0 until 4) {
            out[base + 1 + side * 8 + bins[side]] = 10f
        }
        return out
    }

    @Test
    fun expectedSizesFor416Model() {
        // Strides 8/16/32/64 on 416px: 52^2 + 26^2 + 13^2 + 7^2 anchors.
        assertEquals(3598, NanoDetDecode.expectedAnchors())
        assertEquals(3598 * 33, NanoDetDecode.expectedOutputLength())
    }

    @Test
    fun decodesSingleHotAnchor() {
        // Level stride 8 (52x52), row=10, col=20 -> anchor 540, prior (160, 80).
        // Distances (cells x stride): left 2*8=16, top 1*8=8, right 16, bottom 24
        // -> box (144,72)-(176,104) in 416-space, center (160,88), size 32x32.
        // Frame 832x416 scales x by 2, y by 1.
        val detections = NanoDetDecode.decode(
            tensorWithAnchor(anchorIndex = 540, score = 0.9f),
            frameW = 832, frameH = 416,
        )
        assertEquals(1, detections.size)
        val d = detections[0]
        assertEquals(320f, d.x, 0.5f)
        assertEquals(88f, d.y, 0.5f)
        assertEquals(64f, d.w, 0.5f)
        assertEquals(32f, d.h, 0.5f)
        assertEquals(0.9f, d.score, 1e-6f)
    }

    @Test
    fun boxIsClampedAtImageEdge() {
        // First stride-64 anchor (index 2704+676+169=3549), prior (0,0):
        // distances 1 cell * 64px each side -> box clamps to (0,0)-(64,64).
        val detections = NanoDetDecode.decode(
            tensorWithAnchor(anchorIndex = 3549, score = 0.8f, bins = intArrayOf(1, 1, 1, 1)),
            frameW = 416, frameH = 416,
        )
        assertEquals(1, detections.size)
        val d = detections[0]
        assertEquals(32f, d.x, 0.5f)
        assertEquals(32f, d.y, 0.5f)
        assertEquals(64f, d.w, 0.5f)
        assertEquals(64f, d.h, 0.5f)
    }

    @Test
    fun belowThresholdAndShortTensorsYieldNothing() {
        assertTrue(
            NanoDetDecode.decode(
                tensorWithAnchor(anchorIndex = 540, score = 0.2f),
                frameW = 416, frameH = 416,
            ).isEmpty()
        )
        assertTrue(NanoDetDecode.decode(FloatArray(10), 416, 416).isEmpty())
        assertTrue(
            NanoDetDecode.decode(
                tensorWithAnchor(anchorIndex = 0, score = Float.NaN),
                frameW = 416, frameH = 416,
            ).isEmpty()
        )
    }

    @Test
    fun nmsSuppressesOverlappingLowerScore() {
        val strong = Detection(x = 100f, y = 100f, w = 40f, h = 40f, score = 0.9f)
        val overlap = Detection(x = 104f, y = 100f, w = 40f, h = 40f, score = 0.8f)
        val far = Detection(x = 300f, y = 300f, w = 40f, h = 40f, score = 0.7f)
        val kept = NanoDetDecode.nms(listOf(overlap, far, strong), 0.6f, 20)
        assertEquals(2, kept.size)
        assertEquals(0.9f, kept[0].score, 1e-6f)
        assertEquals(0.7f, kept[1].score, 1e-6f)
    }

    @Test
    fun backendSettingMapping() {
        assertEquals(DetectorBackend.NONE, DetectorBackend.fromSetting(null))
        assertEquals(DetectorBackend.NONE, DetectorBackend.fromSetting("none"))
        assertEquals(DetectorBackend.NANODET, DetectorBackend.fromSetting("nanodet"))
        assertEquals(DetectorBackend.NONE, DetectorBackend.fromSetting("junk"))
    }

    @Test
    fun relockPolicyGates() {
        val strong = Detection(x = 10f, y = 10f, w = 20f, h = 20f, score = 0.9f)
        val weak = Detection(x = 10f, y = 10f, w = 20f, h = 20f, score = 0.4f)
        assertNull(RelockPolicy.bestDetection(2, listOf(strong)))
        assertEquals(strong, RelockPolicy.bestDetection(3, listOf(weak, strong)))
        assertNull(RelockPolicy.bestDetection(9, listOf(weak)))
        assertNull(RelockPolicy.bestDetection(9, emptyList()))
    }
}
