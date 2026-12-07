/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.react.fabric

import android.os.Looper.getMainLooper
import android.view.View
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactTestHelper
import com.facebook.react.fabric.mounting.MountingManager
import com.facebook.react.fabric.mounting.mountitems.MountItem
import com.facebook.react.internal.featureflags.ReactNativeFeatureFlags
import com.facebook.react.internal.featureflags.ReactNativeFeatureFlagsForTests
import com.facebook.react.modules.core.ReactChoreographer
import com.facebook.react.uimanager.ViewManagerRegistry
import com.facebook.testutils.fakes.FakeBatchEventDispatchedListener
import com.facebook.testutils.shadows.ShadowFabricUIManagerBinding
import com.facebook.testutils.shadows.ShadowNativeLoader
import com.facebook.testutils.shadows.ShadowPerformanceTracer
import com.facebook.testutils.shadows.ShadowSoLoader
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/**
 * Mount items committed off the UI thread while the host is not resumed are drained by a UI-thread
 * post, since the frame callback only runs while resumed. ReactChoreographer is mocked, so no frame
 * callback ever runs here: anything executed came from such a post.
 */
@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(
    shadows =
        [
            ShadowSoLoader::class,
            ShadowNativeLoader::class,
            ShadowPerformanceTracer::class,
            ShadowFabricUIManagerBinding::class,
        ]
)
class FabricUIManagerHostPauseTest {

  private lateinit var reactContext: ReactApplicationContext
  private lateinit var underTest: FabricUIManager
  private var reactChoreographerOriginal: ReactChoreographer? = null
  private var executionCount = 0

  private val mountItem =
      object : MountItem {
        override fun execute(mountingManager: MountingManager) {
          executionCount++
        }

        override fun getSurfaceId(): Int = View.NO_ID
      }

  @Before
  fun setup() {
    ReactNativeFeatureFlagsForTests.setUp()
    reactChoreographerOriginal = ReactChoreographer.overrideInstanceForTest(mock<ReactChoreographer>())
    reactContext = ReactTestHelper.createCatalystContextForTest()
    underTest =
        FabricUIManager(
            reactContext,
            ViewManagerRegistry(emptyList()),
            FakeBatchEventDispatchedListener(),
        )
  }

  @After
  fun tearDown() {
    ReactChoreographer.overrideInstanceForTest(reactChoreographerOriginal)
    ReactNativeFeatureFlags.dangerouslyReset()
  }

  private fun scheduleFromBackgroundThread(item: MountItem) {
    val method =
        FabricUIManager::class
            .java
            .getDeclaredMethod(
                "scheduleMountItem",
                MountItem::class.java,
                Integer.TYPE,
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                java.lang.Long.TYPE,
                Integer.TYPE,
                java.lang.Boolean.TYPE,
            )
    method.isAccessible = true
    var error: Throwable? = null
    val thread = Thread {
      try {
        method.invoke(underTest, item, 0, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0, false)
      } catch (t: Throwable) {
        error = t
      }
    }
    thread.start()
    thread.join()
    error?.let { throw it }
  }

  @Test
  fun paused_backgroundCommits_drainOnUiThread() {
    underTest.onHostPause()
    // Run the drain onHostPause posts, so only the commits themselves can trigger the next one.
    shadowOf(getMainLooper()).idle()

    scheduleFromBackgroundThread(mountItem)
    scheduleFromBackgroundThread(mountItem)
    assertThat(executionCount).isZero()

    shadowOf(getMainLooper()).idle()

    assertThat(executionCount).isEqualTo(2)
  }

  @Test
  fun resumed_backgroundCommit_isLeftToFrameCallback() {
    underTest.onHostResume()

    scheduleFromBackgroundThread(mountItem)
    shadowOf(getMainLooper()).idle()

    assertThat(executionCount).isZero()
  }

  @Test
  fun resumedBeforePostRuns_backgroundCommit_isLeftToFrameCallback() {
    underTest.onHostPause()
    scheduleFromBackgroundThread(mountItem)

    underTest.onHostResume()
    shadowOf(getMainLooper()).idle()

    assertThat(executionCount).isZero()
  }

  @Test
  fun notYetResumed_backgroundCommit_drainsOnUiThread() {
    scheduleFromBackgroundThread(mountItem)
    shadowOf(getMainLooper()).idle()

    assertThat(executionCount).isEqualTo(1)
  }

  @Test
  fun commitQueuedJustBeforePause_drainsAfterPause() {
    underTest.onHostResume()
    scheduleFromBackgroundThread(mountItem)
    shadowOf(getMainLooper()).idle()
    assertThat(executionCount).isZero()

    underTest.onHostPause()
    shadowOf(getMainLooper()).idle()

    assertThat(executionCount).isEqualTo(1)
  }

  @Test
  fun pausedDrain_drainsPreallocationQueueBeforeMountItems() {
    val binding = FabricUIManagerBinding()
    underTest.setBinding(binding)
    underTest.onHostPause()
    shadowOf(getMainLooper()).idle()

    val events = mutableListOf<String>()
    Shadow.extract<ShadowFabricUIManagerBinding>(binding).onDrainPreallocateViewsQueue = {
      events.add("preallocate")
    }
    scheduleFromBackgroundThread(
        object : MountItem {
          override fun execute(mountingManager: MountingManager) {
            events.add("mount")
          }

          override fun getSurfaceId(): Int = View.NO_ID
        }
    )
    shadowOf(getMainLooper()).idle()

    assertThat(events).containsExactly("preallocate", "mount")
  }
}
