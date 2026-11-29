package com.example.core.media

import com.example.core.media.audio.AudioFadeCurve
import com.example.core.media.audio.AudioTrackMixer
import com.example.core.media.engine.AdaptiveSharpenZoomBlurGlEffect
import com.example.core.media.engine.CinematicFinishGlEffect
import com.example.core.media.engine.KeyframeMedia3Effects
import com.example.core.media.engine.LutPresetTextureCache
import com.example.core.media.engine.Media3EngineBackend
import com.example.core.media.engine.TimelineRenderPlanner
import com.example.core.media.engine.TransitionVisualMath
import com.example.core.media.model.EngineTelemetryTracker
import com.example.core.media.model.ExportBitrateCalculator
import com.example.core.media.model.ExportPreset
import com.example.core.model.BuiltInEffectCatalog
import com.example.core.model.ClipKeyframe
import com.example.core.model.ClipKind
import com.example.core.model.ClipTransition
import com.example.core.model.ColorGradeBounds
import com.example.core.model.ColorGradingEngine
import com.example.core.model.ExportConfig
import com.example.core.model.ExportQualityTier
import com.example.core.model.ExportResolutionOption
import com.example.core.model.KeyframeInterpolation
import com.example.core.model.MediaAsset
import com.example.core.model.MediaFingerprint
import com.example.core.model.MediaType
import com.example.core.model.ShaderEffectType
import com.example.core.model.TimelineClip
import com.example.core.model.TimelineState
import com.example.core.model.Track
import com.example.core.model.TrackType
import com.example.core.model.TransitionType
import com.example.core.model.VideoClipConfig
import com.example.core.model.VideoCodec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TurboEngineAndEffectsTest {

  @Before
  fun setUp() {
    EngineTelemetryTracker.reset()
  }

  @After
  fun tearDown() {
    EngineTelemetryTracker.reset()
  }

  @Test
  fun exportBitrateCalculator_scalesAcrossResolutionsFpsCodecAndComplexity() {
    val cfg720_24_std =
      ExportBitrateCalculator.buildCustomExportConfig(
        resolution = ExportResolutionOption.HD_720P,
        isVertical = true,
        fps = 24,
        videoCodec = VideoCodec.H264,
        qualityTier = ExportQualityTier.STANDARD,
        activeFxComplexityCount = 0,
      )
    val cfg1080_30_high =
      ExportBitrateCalculator.buildCustomExportConfig(
        resolution = ExportResolutionOption.FHD_1080P,
        isVertical = true,
        fps = 30,
        videoCodec = VideoCodec.H264,
        qualityTier = ExportQualityTier.HIGH,
        activeFxComplexityCount = 0,
      )
    val cfg4k_60_ultra =
      ExportBitrateCalculator.buildCustomExportConfig(
        resolution = ExportResolutionOption.UHD_4K,
        isVertical = false,
        fps = 60,
        videoCodec = VideoCodec.H264,
        qualityTier = ExportQualityTier.ULTRA,
        activeFxComplexityCount = 4,
      )
    val cfg4k_60_hevc =
      ExportBitrateCalculator.buildCustomExportConfig(
        resolution = ExportResolutionOption.UHD_4K,
        isVertical = false,
        fps = 60,
        videoCodec = VideoCodec.HEVC,
        qualityTier = ExportQualityTier.ULTRA,
        activeFxComplexityCount = 4,
      )

    assertEquals(720 to 1280, cfg720_24_std.width to cfg720_24_std.height)
    assertEquals(24, cfg720_24_std.fps)
    assertEquals(1080 to 1920, cfg1080_30_high.width to cfg1080_30_high.height)
    assertEquals(3840 to 2160, cfg4k_60_ultra.width to cfg4k_60_ultra.height)
    assertTrue(cfg720_24_std.videoBitrateKbps < cfg1080_30_high.videoBitrateKbps)
    assertTrue(cfg1080_30_high.videoBitrateKbps < cfg4k_60_ultra.videoBitrateKbps)
    assertTrue(cfg4k_60_hevc.videoBitrateKbps < cfg4k_60_ultra.videoBitrateKbps)
  }

  @Test
  fun hardwareFallbackLadder_stepsDown4kTo1080pThen60fpsTo30fpsThenHevcToH264() {
    val start4k60Hevc = ExportPreset.UHD_4K_HEVC.config
    val step1 = Media3EngineBackend.computeNextHardwareFallbackConfig(start4k60Hevc)
    assertNotNull(step1)
    assertEquals(1080, step1!!.first.width)
    assertEquals(1920, step1.first.height)
    assertEquals(60, step1.first.fps)
    assertTrue(step1.second.contains("4K"))

    val step2 = Media3EngineBackend.computeNextHardwareFallbackConfig(step1.first)
    assertNotNull(step2)
    assertEquals(30, step2!!.first.fps)
    assertTrue(step2.second.contains("60 fps"))

    val step3 = Media3EngineBackend.computeNextHardwareFallbackConfig(step2.first)
    assertNotNull(step3)
    assertEquals(VideoCodec.H264, step3!!.first.videoCodec)
    assertTrue(step3.second.contains("H.264"))

    val step4 = Media3EngineBackend.computeNextHardwareFallbackConfig(step3.first)
    assertNull(step4)
  }

  @Test
  fun builtInEffectCatalog_registersAll8ShadersAndAppliesChainNonDestructively() {
    assertEquals(8, BuiltInEffectCatalog.SHADER_SPECS.size)
    val registeredTypes = BuiltInEffectCatalog.SHADER_SPECS.map { it.type }.toSet()
    assertEquals(ShaderEffectType.entries.toSet(), registeredTypes)

    val cineChain = BuiltInEffectCatalog.findChainById("chain_cine_kodak")
    assertNotNull(cineChain)
    val applied = cineChain!!.applyToVideoConfig(VideoClipConfig())
    assertEquals("kodak_2383", applied.lutPresetId)
    assertTrue(applied.filmGrain > 0.1f)
    assertTrue(applied.highlightGlow > 0.1f)
    assertTrue(applied.sCurveContrast > 0.1f)
    assertTrue(applied.vignette > 0.1f)
  }

  @Test
  fun colorPipeline_sCurveContrastMatchesCpuEvaluation() {
    val cfg = VideoClipConfig(sCurveContrast = 0.6f)
    val pipeline = ColorGradingEngine.buildPipeline(videoCfg = cfg, adjustmentCfg = null)
    val darkOut = ColorGradingEngine.evaluatePixelThroughPipeline(0.2f, 0.2f, 0.2f, pipeline)
    val brightOut = ColorGradingEngine.evaluatePixelThroughPipeline(0.8f, 0.8f, 0.8f, pipeline)
    // S-Curve darkens shadows (< 0.2) and boosts highlights (> 0.8)
    assertTrue(darkOut[0] < 0.2f)
    assertTrue(brightOut[0] > 0.8f)
  }

  @Test
  fun keyframeEvaluator_supportsCubicBezierAndShaderInterpolation() {
    val clip =
      TimelineClip(
        clipId = "v1",
        trackId = "t1",
        kind = ClipKind.VIDEO,
        label = "clip",
        timelineStartMs = 0L,
        timelineEndMs = 2_000L,
        sourceInMs = 0L,
        sourceOutMs = 2_000L,
        assetId = "a1",
        videoConfig =
          VideoClipConfig(
            keyframes =
              listOf(
                ClipKeyframe(
                  keyframeId = "k0",
                  offsetMs = 0L,
                  scale = 1.0f,
                  interpolation = KeyframeInterpolation.CUBIC_BEZIER,
                  bezierX1 = 0.16f,
                  bezierY1 = 1.0f,
                  bezierX2 = 0.30f,
                  bezierY2 = 1.0f,
                  filmGrain = 0.0f,
                  highlightGlow = 0.0f,
                  sCurveContrast = 0.0f,
                ),
                ClipKeyframe(
                  keyframeId = "k1",
                  offsetMs = 1_000L,
                  scale = 2.0f,
                  filmGrain = 0.8f,
                  highlightGlow = 0.6f,
                  sCurveContrast = 0.5f,
                ),
              ),
          ),
      )

    val evalAt250 = clip.evaluatePropertiesAt(250L)
    // Snappy Bézier curve reaches > 1.5x well before linear midpoint (1.25x)
    assertTrue("Expected Bézier scale > 1.45, got ${evalAt250.scale}", evalAt250.scale > 1.45f)
    assertTrue(evalAt250.filmGrain > 0.35f)
    assertTrue(evalAt250.highlightGlow > 0.25f)
    assertTrue(evalAt250.sCurveContrast > 0.2f)

    // Effects builder attaches CinematicFinishGlEffect when keyframed filmGrain/highlightGlow exist
    val effects =
      KeyframeMedia3Effects.buildEffectsForClip(
        clip = clip,
        adjustment = null,
        sourceWidth = 1080,
        sourceHeight = 1920,
      )
    assertTrue(effects.any { it is CinematicFinishGlEffect })

    val sharpClip =
      clip.copy(
        videoConfig = VideoClipConfig(sharpen = 0.5f, radialBlur = 0.3f),
      )
    val sharpEffects =
      KeyframeMedia3Effects.buildEffectsForClip(
        clip = sharpClip,
        adjustment = null,
        sourceWidth = 1080,
        sourceHeight = 1920,
      )
    assertTrue(sharpEffects.any { it is AdaptiveSharpenZoomBlurGlEffect })
  }

  @Test
  fun equalPowerAudioCrossfade_maintainsConstantPowerSumOfSquares() {
    val dur = 1_000L
    val fadeInStart = 0L
    val fadeOutStart = 0L
    for (step in 0..10) {
      val tMs = step * 100L
      val gIn =
        AudioTrackMixer.computeFadeGain(
          clipRelativeMs = fadeInStart + tMs,
          clipDurationMs = dur,
          fadeInMs = dur,
          fadeOutMs = 0L,
          curve = AudioFadeCurve.EQUAL_POWER,
        )
      val gOut =
        AudioTrackMixer.computeFadeGain(
          clipRelativeMs = fadeOutStart + tMs,
          clipDurationMs = dur,
          fadeInMs = 0L,
          fadeOutMs = dur,
          curve = AudioFadeCurve.EQUAL_POWER,
        )
      val power = gIn * gIn + gOut * gOut
      assertTrue("Equal-power sum at $tMs ms expected ~1.0 but was $power", abs(power - 1f) < 0.015f)
      val expectedIn = sin((tMs.toDouble() / dur.toDouble()) * (PI * 0.5)).toFloat()
      assertEquals(expectedIn, gIn, 0.01f)
    }
  }

  @Test
  fun renderPlannerAndTransitionMath_wireOverlappingAudioAndNewTransitions() {
    val asset =
      MediaAsset(
        assetId = "a1",
        type = MediaType.VIDEO,
        displayName = "sample.mp4",
        relativePath = "media/sample.mp4",
        fingerprint = MediaFingerprint(128L, 10_000L, "sha", "video/mp4", 1080, 1920, 60f, hasAudio = true),
      )
    val dummyDir = File("/tmp")
    val clip1 =
      TimelineClip(
        clipId = "c1",
        trackId = "v1",
        kind = ClipKind.VIDEO,
        label = "A",
        timelineStartMs = 0L,
        timelineEndMs = 3_000L,
        sourceInMs = 0L,
        sourceOutMs = 3_000L,
        assetId = "a1",
        videoConfig =
          VideoClipConfig(
            transitionOut = ClipTransition(TransitionType.ZOOM_IN, durationMs = 600L),
          ),
      )
    val clip2 =
      TimelineClip(
        clipId = "c2",
        trackId = "v1",
        kind = ClipKind.VIDEO,
        label = "B",
        timelineStartMs = 3_000L,
        timelineEndMs = 6_000L,
        sourceInMs = 3_000L,
        sourceOutMs = 6_000L,
        assetId = "a1",
        videoConfig =
          VideoClipConfig(
            transitionIn = ClipTransition(TransitionType.SLIDE_UP, durationMs = 600L),
          ),
      )
    val timeline =
      TimelineState(
        tracks = listOf(Track("v1", TrackType.VIDEO, 0, "V1")),
        clips = listOf(clip1, clip2),
      )
    val plan =
      TimelineRenderPlanner.buildPlan(
        timeline = timeline,
        assets = listOf(asset),
        projectRootDir = dummyDir,
        useProxies = false,
      )
    assertEquals(1, plan.transitionOverlaps.size)
    assertEquals(600L, plan.transitionOverlaps.first().durationMs)
    assertEquals(AudioFadeCurve.EQUAL_POWER, plan.videoSegments[0].audioFadeCurve)
    assertEquals(AudioFadeCurve.EQUAL_POWER, plan.videoSegments[1].audioFadeCurve)
    assertTrue(plan.videoSegments[0].audioFadeOutMs >= 600L)
    assertTrue(plan.videoSegments[1].audioFadeInMs >= 600L)

    val slideUpState =
      TransitionVisualMath.evaluate(
        transitionIn = ClipTransition(TransitionType.SLIDE_UP, 600L),
        transitionOut = null,
        offsetMs = 0L,
        clipDurationMs = 3_000L,
      )
    assertTrue(slideUpState.slideOffsetYFraction > 0.9f)

    val zoomInMid =
      TransitionVisualMath.evaluate(
        transitionIn = ClipTransition(TransitionType.ZOOM_IN, 600L),
        transitionOut = null,
        offsetMs = 300L,
        clipDurationMs = 3_000L,
      )
    assertTrue(zoomInMid.zoomFactor < 1.0f)
  }

  @Test
  fun telemetryTracker_andLutCacheBudgetUpdateMetricsCleanly() {
    EngineTelemetryTracker.recordCompileTime(durationMs = 14L, shaderPassCount = 4)
    EngineTelemetryTracker.recordPreviewFrame(frameTimeMs = 16.6f, targetFps = 60)
    EngineTelemetryTracker.recordCacheAccess(hit = true)
    EngineTelemetryTracker.recordCacheAccess(hit = true)
    EngineTelemetryTracker.recordCacheAccess(hit = false)
    EngineTelemetryTracker.recordPoolReuse(3L)
    EngineTelemetryTracker.recordEncoderSelection("c2.qti.hevc.encoder", isHardware = true)
    LutPresetTextureCache.clear()

    val snap = EngineTelemetryTracker.snapshot()
    assertEquals(14L, snap.lastCompileDurationMs)
    assertEquals(4, snap.activeShaderPassCount)
    assertEquals(60, snap.previewTargetFps)
    assertTrue(snap.measuredPreviewFps > 45f)
    assertEquals(3L, snap.bufferPoolReuseCount)
    assertTrue(snap.cacheHitRatePercent > 60f)
    assertTrue(snap.lastEncoderIsHardware)
    assertEquals(ColorGradeBounds.DEFAULT_VIGNETTE_RADIUS, 0.65f, 0.001f)
  }
}
