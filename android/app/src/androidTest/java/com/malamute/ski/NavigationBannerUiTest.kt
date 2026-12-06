package com.malamute.ski

import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.nav.ActiveNavUiSnapshot
import com.malamute.ski.nav.SkiRouteAdapter
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.ui.components.NavigationScreen
import com.malamute.ski.ui.theme.MalamuteTheme
import org.junit.AfterClass
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Verifies [NavigationScreen] Compose banner ergonomics on `Pixel_10` API 37 via
 * ActivityScenario + real Android AccessibilityNodeProvider + MotionEvent tap
 * (without Espresso hidden-API InputManager.getInstance reflection).
 */
@RunWith(AndroidJUnit4::class)
class NavigationBannerUiTest {

    companion object {
        private lateinit var mammoth: SkiGraph

        @JvmStatic
        @BeforeClass
        fun setUp() {
            val testCtx = InstrumentationRegistry.getInstrumentation().context
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            val outDir = File(targetCtx.cacheDir, "m4-banner-ui-pack")
            if (outDir.exists()) outDir.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { input ->
                PackExtractor.extractZipToDirectory(input, outDir)
            }
            mammoth = SkiGraphStore.load(outDir)
        }

        @JvmStatic
        @AfterClass
        fun tearDown() {
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            File(targetCtx.cacheDir, "m4-banner-ui-pack").deleteRecursively()
        }
    }

    @Test
    fun tappingInstructionsViewBannerStaysConstrainedWithVisibleControlsInDaylight() {
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val skiRoute = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            RouteDestination.PoiTarget(advCenter),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        ).routes.first { it.steps.size >= 4 }

        val adapter = SkiRouteAdapter()
        val adapted = adapter.toFerrostarRoute(skiRoute)
        val curMeta = adapter.metaForStep(adapted.ferrostarRoute.steps[0])!!
        val nextMeta = adapter.metaForStep(adapted.ferrostarRoute.steps[1])!!
        val snapshot = ActiveNavUiSnapshot(
            isNavigating = true,
            routeUuid = adapted.routeUuid,
            activeSkiRoute = skiRoute,
            currentStepMeta = curMeta,
            nextStepMeta = nextMeta,
            visualInstruction = adapted.ferrostarRoute.steps[0].visualInstructions.first(),
            remainingFerrostarSteps = adapted.ferrostarRoute.steps,
            distanceToNextManeuverM = 180.0,
            durationToNextManeuverS = 25.0,
            distanceRemainingM = skiRoute.totalDistanceMeters,
            durationRemainingS = skiRoute.totalDurationSeconds,
            destinationLabel = skiRoute.destinationLabel
        )
        val bannerText = adapted.ferrostarRoute.steps[0].visualInstructions.first().primaryContent.text

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            var density = 2.625f
            scenario.onActivity { activity ->
                density = activity.resources.displayMetrics.density
                activity.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        NavigationScreen(
                            snapshot = snapshot,
                            gradingSystem = GradingSystem.NA,
                            unitSystem = UnitSystem.METRIC,
                            cameraMode = MapCameraMode.FOLLOW_COURSE_UP,
                            lightingMode = MapLightingMode.DAYLIGHT,
                            isNight = false,
                            showRecenter = false,
                            pendingUndoTrailName = null,
                            pendingUndoSubtitle = null,
                            pendingUndoSeconds = 0,
                            externalHintMessage = null,
                            onToggleCameraMode = {},
                            onToggleLightingMode = {},
                            onRecenter = {},
                            onRepeatCue = {},
                            onToggleMute = {},
                            onDetour = {},
                            onUndoClosure = {},
                            onEndNavigation = {}
                        )
                    }
                }
            }

            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            Thread.sleep(250)

            var bannerRect: Rect? = null
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline && bannerRect == null) {
                val nodes = findAllAccessibilityNodes()
                bannerRect = nodes.firstOrNull { it.text?.toString() == bannerText }?.let { n ->
                    Rect().also { n.getBoundsInScreen(it) }
                }
                if (bannerRect == null) Thread.sleep(100)
            }
            val bannerRectSafe = bannerRect ?: error("Expected InstructionsView banner node '$bannerText'")
            // Tap the InstructionsView banner on instrumentation thread via real MotionEvent
            val cx = bannerRectSafe.centerX().toFloat()
            val cy = bannerRectSafe.centerY().toFloat()
            val inst = InstrumentationRegistry.getInstrumentation()
            val downTime = SystemClock.uptimeMillis()
            inst.sendPointerSync(MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, cx, cy, 0))
            inst.sendPointerSync(MotionEvent.obtain(downTime, downTime + 40, MotionEvent.ACTION_UP, cx, cy, 0))
            inst.waitForIdleSync()
            Thread.sleep(300)

            // Verify THEN bar, expanded timeline drawer, right rail, and corner glove pads remain visible and unoccluded
            val nodesAfter = findAllAccessibilityNodes()
            val allTexts = nodesAfter.mapNotNull { it.text?.toString() }
            val allDescs = nodesAfter.mapNotNull { it.contentDescription?.toString() }
            val detourTextNode = nodesAfter.firstOrNull { it.text?.toString() == "DETOUR" }
                ?: error("Expected DETOUR node after tapping banner")
            var detourPadNode: AccessibilityNodeInfo? = detourTextNode
            while (detourPadNode != null && !detourPadNode.isClickable) {
                detourPadNode = detourPadNode.parent
            }
            val detourTop = Rect().apply { (detourPadNode ?: detourTextNode).getBoundsInScreen(this) }.top
            val thenTop = nodesAfter.firstOrNull { it.text?.toString() == "THEN" }
                ?.let { Rect().apply { it.getBoundsInScreen(this) }.top } ?: Int.MAX_VALUE

            var drawerBottom = -1
            scenario.onActivity { activity ->
                val rootView = activity.window.decorView.findViewById<ViewGroup>(android.R.id.content)
                val composeRoot = findRootForTest(rootView)
                    ?: error("Could not find Compose RootForTest")
                val drawerNode = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                    .firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "expanded_timeline_drawer" }
                    ?: error("Expected expanded_timeline_drawer semantics node after tapping banner")
                drawerBottom = drawerNode.boundsInWindow.bottom.toInt()
            }

            assertTrue("Expected Collapse route steps contentDescription after tap: $allDescs", "Collapse route steps" in allDescs)
            assertTrue("Expected THEN dock visible after tapping banner: $allTexts", "THEN" in allTexts)
            assertTrue("Expected DETOUR visible: $allTexts", "DETOUR" in allTexts)
            assertTrue("Expected HOLD TO END visible: $allTexts", "HOLD TO END" in allTexts)
            assertTrue("Expected CRS visible: $allTexts", "CRS" in allTexts)
            assertTrue(
                "Expected expanded banner + THEN ($thenTop px) to stay well above bottom controls ($detourTop px)",
                thenTop < detourTop && thenTop < (360f * density).toInt()
            )
            assertTrue(
                "Expected expanded timeline drawer bottom ($drawerBottom px) > THEN top ($thenTop px) and <= DETOUR top ($detourTop px)",
                drawerBottom > thenTop && drawerBottom <= detourTop
            )
        }
    }

    private fun findRootForTest(view: View): RootForTest? {
        if (view is RootForTest) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findRootForTest(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findAllAccessibilityNodes(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val rootNode = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
            ?: return out

        fun dfs(node: AccessibilityNodeInfo) {
            out.add(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                dfs(child)
            }
        }
        dfs(rootNode)
        return out
    }
}
