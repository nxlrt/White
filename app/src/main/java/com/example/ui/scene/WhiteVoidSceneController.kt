package com.example.ui.scene

import android.content.Context
import android.opengl.Matrix
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceView
import androidx.compose.ui.geometry.Offset
import com.example.data.local.WorldObjectEntity
import com.example.domain.CompanionAction
import com.example.domain.CompanionMood
import com.example.domain.WorldMap
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.SwapChain
import com.google.android.filament.TransformManager
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import com.google.android.filament.utils.Utils
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-white Filament 3D scene controller:
 * - Renders #FFFFFF pure white void with subtle hairline floor grid + soft shadow disc
 * - Loads midnight_doll_rigged_lite.glb (or user-imported .glb) scaled to ~1.60m standing on y=0
 * - Supports glTF AnimationMixer clips OR procedural bone animation relative to cached rest matrices
 * - Supports picking up & carrying 3D props in hand_r, winding music box, reading book, sleeping on bed
 * - Full free camera: 1-finger orbit, 2-finger pan + pinch zoom, plus toggleable Follow Chibi mode
 */
class WhiteVoidSceneController(
    private val context: Context,
    private val onPropTapped: (String) -> Unit,
    private val onFollowModeChanged: (Boolean) -> Unit,
    private val onHeadScreenProjected: (Offset?) -> Unit
) {

    companion object {
        private const val TAG = "WhiteVoidScene"
        private const val DEFAULT_MODEL_ASSET = "models/midnight_doll_rigged_lite.glb"
        private const val FALLBACK_MODEL_ASSET = "models/chibi_default.glb"

        init {
            Utils.init()
        }
    }

    private class BoneRest(
        val entity: Int,
        val restLocal: FloatArray,
        val restCharRot: FloatArray, // 3x3 stored in 4x4 upper-left
        val restCharRotInv: FloatArray
    )

    private class HumanoidRig {
        val bones = mutableMapOf<String, BoneRest>()
        val isHumanoid: Boolean
            get() = bones.containsKey("pelvis") &&
                bones.containsKey("upperarm_l") &&
                bones.containsKey("upperarm_r") &&
                bones.containsKey("thigh_l") &&
                bones.containsKey("thigh_r")

        // Simple chibi node rig fallback (for chibi_default.glb)
        var chibiHeadNode: Int = 0
        var chibiBodyNode: Int = 0
        var chibiLeftArmNode: Int = 0
        var chibiRightArmNode: Int = 0
        var chibiEyeLeftNode: Int = 0
        var chibiEyeRightNode: Int = 0
        var chibiMouthNode: Int = 0
        val isSimpleChibiRig: Boolean
            get() = !isHumanoid && chibiHeadNode != 0 && chibiBodyNode != 0
    }

    private val engine: Engine = Engine.create()
    private val renderer: Renderer = engine.createRenderer()
    private val scene: Scene = engine.createScene()
    private val view: View = engine.createView()
    private val cameraEntity: Int = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val skybox: Skybox = Skybox.Builder().color(1f, 1f, 1f, 1f).build(engine)
    private val indirectLight: IndirectLight = IndirectLight.Builder()
        .irradiance(1, floatArrayOf(0.95f, 0.95f, 0.95f))
        .intensity(22_000f)
        .build(engine)
    private val keyLightEntity: Int = EntityManager.get().create()
    private val fillLightEntity: Int = EntityManager.get().create()

    private val materialProvider = UbershaderProvider(engine)
    private val assetLoader = AssetLoader(engine, materialProvider, EntityManager.get())
    private val resourceLoader = ResourceLoader(engine)

    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private var swapChain: SwapChain? = null
    private var attachedSurfaceView: SurfaceView? = null

    private var viewportWidth = 1080
    private var viewportHeight = 1920

    // Free camera parameters (orbit + pan + zoom + follow)
    private var orbitYawRad = 0.25f
    private var orbitPitchRad = 0.34f
    private var orbitDistance = 4.2f
    private val cameraTarget = floatArrayOf(0f, 0.85f, 0.2f)

    @Volatile var followChibi: Boolean = true

    // Gesture tracking
    private var activePointerId = -1
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downTouchX = 0f
    private var downTouchY = 0f
    private var isDragging = false
    private var prevPinchDist = 0f
    private var prevTwoFingerMidX = 0f
    private var prevTwoFingerMidY = 0f

    // Assets
    private var gridAsset: FilamentAsset? = null
    private var shadowAsset: FilamentAsset? = null
    private var characterAsset: FilamentAsset? = null
    private var currentCharacterSource: String = ""
    private var charNormScale = 1f
    private var charNormGroundOffset = 0f
    private var charHeadHeightLocal = 1.62f
    private var rig = HumanoidRig()

    private val propAssets = mutableMapOf<String, FilamentAsset>()
    private var renderedObjects: List<WorldObjectEntity> = emptyList()

    // Live simulation visual state
    @Volatile var companionX: Float = 0f
    @Volatile var companionZ: Float = 0.35f
    @Volatile var companionYawDeg: Float = 0f
    @Volatile var isWalking: Boolean = false
    @Volatile var isTalking: Boolean = false
    @Volatile var mood: CompanionMood = CompanionMood.CURIOUS
    @Volatile var action: CompanionAction = CompanionAction.IDLE
    @Volatile var holdingObjectId: String? = null
    @Volatile var bedPosX: Float = 1.85f
    @Volatile var bedPosZ: Float = 1.35f
    @Volatile var activeMap: WorldMap = WorldMap.MAIN_ROOM

    private var walkPhase = 0f
    private var animTimeSec = 0f
    private var lastFrameNanos = 0L
    private var isRunning = false

    private val choreographer = Choreographer.getInstance()
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning) return
            choreographer.postFrameCallback(this)

            val dt = if (lastFrameNanos == 0L) 0.016f
            else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.05f)
            lastFrameNanos = frameTimeNanos
            animTimeSec += dt
            if (isWalking) {
                walkPhase += dt * 7.2f
            }

            updateCamera(dt)
            animateCharacter(animTimeSec, dt)
            animateProps(animTimeSec)
            projectHeadToScreen()

            val sc = swapChain
            if (uiHelper.isReadyToRender && sc != null) {
                if (renderer.beginFrame(sc, frameTimeNanos)) {
                    renderer.render(view)
                    renderer.endFrame()
                }
            }
        }
    }

    init {
        scene.skybox = skybox
        scene.indirectLight = indirectLight
        view.scene = scene
        view.camera = camera
        view.isPostProcessingEnabled = false

        renderer.clearOptions = renderer.clearOptions.apply {
            clear = true
            discard = true
            clearColor = floatArrayOf(1f, 1f, 1f, 1f)
        }

        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1.0f, 0.99f, 0.98f)
            .intensity(54_000f)
            .direction(0.35f, -0.52f, -0.78f)
            .castShadows(false)
            .build(engine, keyLightEntity)
        scene.addEntity(keyLightEntity)

        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.98f, 0.99f, 1.0f)
            .intensity(28_000f)
            .direction(-0.45f, -0.25f, 0.85f)
            .castShadows(false)
            .build(engine, fillLightEntity)
        scene.addEntity(fillLightEntity)

        gridAsset = loadGlbFromAssets("models/floor_grid.glb")?.also { scene.addEntities(it.entities) }
        shadowAsset = loadGlbFromAssets("models/shadow_disc.glb")?.also { scene.addEntities(it.entities) }
        loadCharacter(importedPath = null)
    }

    fun attachSurfaceView(surfaceView: SurfaceView) {
        if (attachedSurfaceView === surfaceView) return
        attachedSurfaceView = surfaceView

        uiHelper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                swapChain?.let { engine.destroySwapChain(it) }
                swapChain = engine.createSwapChain(surface)
            }

            override fun onDetachedFromSurface() {
                swapChain?.let {
                    engine.destroySwapChain(it)
                    swapChain = null
                }
            }

            override fun onResized(width: Int, height: Int) {
                viewportWidth = width.coerceAtLeast(1)
                viewportHeight = height.coerceAtLeast(1)
                view.viewport = Viewport(0, 0, viewportWidth, viewportHeight)
                val aspect = viewportWidth.toDouble() / viewportHeight.toDouble()
                camera.setProjection(42.0, aspect, 0.1, 45.0, Camera.Fov.VERTICAL)
            }
        }
        uiHelper.attachTo(surfaceView)

        surfaceView.setOnTouchListener { _, event ->
            handleTouchEvent(event)
            true
        }
    }

    fun start() {
        if (isRunning) return
        isRunning = true
        lastFrameNanos = 0L
        choreographer.postFrameCallback(frameCallback)
    }

    fun stop() {
        isRunning = false
        choreographer.removeFrameCallback(frameCallback)
    }

    fun recenterOnCharacter() {
        followChibi = true
        onFollowModeChanged(true)
    }

    fun destroy() {
        stop()
        uiHelper.detach()
        characterAsset?.let { destroyAsset(it) }
        gridAsset?.let { destroyAsset(it) }
        shadowAsset?.let { destroyAsset(it) }
        propAssets.values.forEach { destroyAsset(it) }
        propAssets.clear()
        scene.removeEntity(keyLightEntity)
        scene.removeEntity(fillLightEntity)
        EntityManager.get().destroy(keyLightEntity)
        EntityManager.get().destroy(fillLightEntity)
        EntityManager.get().destroy(cameraEntity)
        engine.destroySkybox(skybox)
        engine.destroyIndirectLight(indirectLight)
        assetLoader.destroy()
        resourceLoader.destroy()
        materialProvider.destroy()
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        engine.destroy()
    }

    fun syncWorldObjects(objects: List<WorldObjectEntity>, map: WorldMap) {
        activeMap = map
        renderedObjects = objects
        objects.firstOrNull { it.id == "bed" }?.let {
            bedPosX = it.posX
            bedPosZ = it.posZ
        }

        val wantedIds = objects.map { it.id }.toSet()
        val staleIds = propAssets.keys.filter { it !in wantedIds }
        staleIds.forEach { id ->
            propAssets.remove(id)?.let { destroyAsset(it) }
        }

        objects.forEach { obj ->
            if (!propAssets.containsKey(obj.id)) {
                val asset = loadGlbFromAssets(obj.assetPath)
                if (asset != null) {
                    scene.addEntities(asset.entities)
                    propAssets[obj.id] = asset
                    placePropTransform(asset, obj.posX, 0f, obj.posZ, 0f)
                }
            }
        }

        gridAsset?.let { grid ->
            val tm = engine.transformManager
            val inst = tm.getInstance(grid.root)
            if (inst != 0) {
                val m = FloatArray(16)
                Matrix.setIdentityM(m, 0)
                if (map == WorldMap.EMPTY_WHITE_LAND) {
                    Matrix.scaleM(m, 0, 0f, 0f, 0f)
                }
                tm.setTransform(inst, m)
            }
        }
    }

    fun loadCharacter(importedPath: String?) {
        val targetSource = importedPath?.takeIf { File(it).exists() } ?: "assets:$DEFAULT_MODEL_ASSET"
        if (targetSource == currentCharacterSource && characterAsset != null) return

        val loaded = if (targetSource.startsWith("assets:")) {
            loadGlbFromAssets(targetSource.removePrefix("assets:"))
                ?: loadGlbFromAssets(FALLBACK_MODEL_ASSET)
        } else {
            loadGlbFromFile(targetSource)
                ?: loadGlbFromAssets(DEFAULT_MODEL_ASSET)
                ?: loadGlbFromAssets(FALLBACK_MODEL_ASSET)
        } ?: return

        characterAsset?.let { destroyAsset(it) }
        characterAsset = loaded
        currentCharacterSource = targetSource
        scene.addEntities(loaded.entities)

        // Reset root to identity first so world transforms give exact character-space bone rest frames
        val tm = engine.transformManager
        val rootInst = tm.getInstance(loaded.root)
        if (rootInst != 0) {
            val ident = FloatArray(16)
            Matrix.setIdentityM(ident, 0)
            tm.setTransform(rootInst, ident)
        }

        // Scale to ~1.60m tall and align feet onto y = 0
        val box = loaded.boundingBox
        val halfY = box.halfExtent[1].coerceAtLeast(0.05f)
        val fullH = halfY * 2f
        charNormScale = (1.60f / fullH).coerceIn(0.01f, 50f)
        val minY = box.center[1] - halfY
        charNormGroundOffset = -minY * charNormScale
        charHeadHeightLocal = (fullH * charNormScale) + 0.16f

        rig = buildBoneRig(loaded, tm)
    }

    private fun buildBoneRig(asset: FilamentAsset, tm: TransformManager): HumanoidRig {
        val newRig = HumanoidRig()
        val boneNames = listOf(
            "root", "pelvis", "spine_01", "spine_02", "spine_03", "neck_01", "head",
            "clavicle_l", "upperarm_l", "lowerarm_l", "hand_l",
            "clavicle_r", "upperarm_r", "lowerarm_r", "hand_r",
            "thigh_l", "calf_l", "foot_l", "ball_l",
            "thigh_r", "calf_r", "foot_r", "ball_r"
        )
        for (name in boneNames) {
            val entity = findEntityIgnoreCase(asset, name)
            if (entity != 0) {
                val inst = tm.getInstance(entity)
                if (inst != 0) {
                    val localM = FloatArray(16)
                    val worldM = FloatArray(16)
                    tm.getTransform(inst, localM)
                    tm.getWorldTransform(inst, worldM)

                    // Extract pure 3x3 orthonormal rotation in 4x4 matrix form
                    val rot = extractNormalizedRotation4x4(worldM)
                    val rotInv = FloatArray(16)
                    Matrix.transposeM(rotInv, 0, rot, 0)
                    newRig.bones[name] = BoneRest(entity, localM, rot, rotInv)
                }
            }
        }

        // Also detect simple chibi node rig for chibi_default.glb fallback
        newRig.chibiHeadNode = findEntityIgnoreCase(asset, "head")
        newRig.chibiBodyNode = findEntityIgnoreCase(asset, "body")
        newRig.chibiLeftArmNode = findEntityIgnoreCase(asset, "left_arm")
        newRig.chibiRightArmNode = findEntityIgnoreCase(asset, "right_arm")
        newRig.chibiEyeLeftNode = findEntityIgnoreCase(asset, "eye_left")
        newRig.chibiEyeRightNode = findEntityIgnoreCase(asset, "eye_right")
        newRig.chibiMouthNode = findEntityIgnoreCase(asset, "mouth")
        return newRig
    }

    private fun extractNormalizedRotation4x4(m: FloatArray): FloatArray {
        val out = FloatArray(16)
        Matrix.setIdentityM(out, 0)
        for (col in 0..2) {
            val x = m[col * 4 + 0]
            val y = m[col * 4 + 1]
            val z = m[col * 4 + 2]
            val len = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-5f)
            out[col * 4 + 0] = x / len
            out[col * 4 + 1] = y / len
            out[col * 4 + 2] = z / len
        }
        return out
    }

    private fun findEntityIgnoreCase(asset: FilamentAsset, targetName: String): Int {
        for (entity in asset.entities) {
            val name = asset.getName(entity)
            if (name != null && name.equals(targetName, ignoreCase = true)) {
                return entity
            }
        }
        return 0
    }

    private fun loadGlbFromAssets(assetPath: String): FilamentAsset? {
        return try {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            createAssetFromBytes(bytes)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load asset $assetPath", e)
            null
        }
    }

    private fun loadGlbFromFile(filePath: String): FilamentAsset? {
        return try {
            val bytes = File(filePath).readBytes()
            createAssetFromBytes(bytes)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load imported GLB $filePath", e)
            null
        }
    }

    private fun createAssetFromBytes(bytes: ByteArray): FilamentAsset? {
        val direct = ByteBuffer.allocateDirect(bytes.size)
        direct.put(bytes)
        direct.rewind()
        val asset = assetLoader.createAsset(direct) ?: return null
        resourceLoader.loadResources(asset)
        asset.releaseSourceData()
        return asset
    }

    private fun destroyAsset(asset: FilamentAsset) {
        scene.removeEntities(asset.entities)
        assetLoader.destroyAsset(asset)
    }

    private fun placePropTransform(asset: FilamentAsset, x: Float, y: Float, z: Float, yawDeg: Float) {
        val tm = engine.transformManager
        val inst = tm.getInstance(asset.root)
        if (inst == 0) return
        val m = FloatArray(16)
        Matrix.setIdentityM(m, 0)
        Matrix.translateM(m, 0, x, y, z)
        if (yawDeg != 0f) {
            Matrix.rotateM(m, 0, yawDeg, 0f, 1f, 0f)
        }
        tm.setTransform(inst, m)
    }

    private fun updateCamera(dt: Float) {
        if (followChibi) {
            val lerp = (dt * 4.5f).coerceIn(0f, 1f)
            val desiredY = if (action == CompanionAction.SLEEP_ON_BED && !isWalking) 0.55f else 0.88f
            cameraTarget[0] += (companionX - cameraTarget[0]) * lerp
            cameraTarget[1] += (desiredY - cameraTarget[1]) * lerp
            cameraTarget[2] += (companionZ - cameraTarget[2]) * lerp
        }

        val cx = cameraTarget[0] + orbitDistance * cos(orbitPitchRad) * sin(orbitYawRad)
        val cy = cameraTarget[1] + orbitDistance * sin(orbitPitchRad)
        val cz = cameraTarget[2] + orbitDistance * cos(orbitPitchRad) * cos(orbitYawRad)
        camera.lookAt(
            cx.toDouble(), cy.toDouble(), cz.toDouble(),
            cameraTarget[0].toDouble(), cameraTarget[1].toDouble(), cameraTarget[2].toDouble(),
            0.0, 1.0, 0.0
        )
    }

    private fun animateCharacter(t: Float, dt: Float) {
        val asset = characterAsset ?: return
        val tm = engine.transformManager
        val isSleeping = action == CompanionAction.SLEEP_ON_BED && !isWalking
        val isHolding = holdingObjectId != null

        // 1. Place character root in world
        val rootInst = tm.getInstance(asset.root)
        if (rootInst != 0) {
            val m = FloatArray(16)
            Matrix.setIdentityM(m, 0)
            if (isSleeping) {
                // Lie down peacefully on top of the bed mattress
                Matrix.translateM(m, 0, bedPosX, 0.36f, bedPosZ - 0.10f)
                Matrix.rotateM(m, 0, -90f, 1f, 0f, 0f)
                Matrix.scaleM(m, 0, charNormScale, charNormScale, charNormScale)
            } else {
                val walkBob = if (isWalking) abs(sin(walkPhase)) * 0.045f else 0f
                val excitedHop = if (mood == CompanionMood.EXCITED && !isWalking) abs(sin(t * 6.0f)) * 0.06f else 0f
                val swayYaw = if (action == CompanionAction.USE_MUSIC_BOX && !isWalking) sin(t * 2.4f) * 5f else 0f
                Matrix.translateM(
                    m, 0,
                    companionX,
                    charNormGroundOffset + walkBob + excitedHop,
                    companionZ
                )
                Matrix.rotateM(m, 0, companionYawDeg + swayYaw, 0f, 1f, 0f)
                Matrix.scaleM(m, 0, charNormScale, charNormScale, charNormScale)
            }
            tm.setTransform(rootInst, m)
        }

        // Contact shadow follows feet
        shadowAsset?.let { sh ->
            if (isSleeping) {
                placePropTransform(sh, bedPosX, -0.5f, bedPosZ, 0f)
            } else {
                placePropTransform(sh, companionX, 0f, companionZ, 0f)
            }
        }

        // 2. Drive embedded glTF clips if present
        val animator = asset.instance.animator
        if (animator.animationCount > 0) {
            val clipIdx = if (isWalking && animator.animationCount > 1) 1 else 0
            val dur = animator.getAnimationDuration(clipIdx)
            if (dur > 0f) {
                animator.applyAnimation(clipIdx, t % dur)
                animator.updateBoneMatrices()
            }
            return
        }

        // 3. Procedural Humanoid Bone Rig (midnight_doll_rigged_lite.glb & compatible T-pose rigs)
        if (rig.isHumanoid) {
            animateHumanoidBones(tm, t, isSleeping, isHolding)
            animator.updateBoneMatrices()
            return
        }

        // 4. Fallback for chibi_default.glb simple node hierarchy
        if (rig.isSimpleChibiRig) {
            animateSimpleChibiNodes(tm, t, isSleeping)
        }
    }

    private fun animateHumanoidBones(
        tm: TransformManager,
        t: Float,
        isSleeping: Boolean,
        isHolding: Boolean
    ) {
        val walkSwing = if (isWalking) sin(walkPhase) else 0f
        val walkCos = if (isWalking) cos(walkPhase) else 0f

        // Idle breathing & subtle life motion
        val breath = sin(t * 2.1f)
        val idleSway = sin(t * 1.1f)

        // Pelvis bob / twist
        val pelvisTwistY = if (isWalking) walkSwing * 5f else idleSway * 1.5f
        applyCharRotation(tm, "pelvis", listOf(
            CharRot(pelvisTwistY, 0f, 1f, 0f)
        ))

        // Spine breathing + gentle lean/twist
        val spineForward = when {
            isSleeping -> 0f
            action == CompanionAction.READ_BOOK && !isWalking -> 14f
            action == CompanionAction.INSPECT_ITEM && !isWalking -> 8f
            mood == CompanionMood.SAD -> 8f
            else -> breath * 1.8f
        }
        val spineTwist = if (isWalking) -walkSwing * 6f else idleSway * 2f
        applyCharRotation(tm, "spine_01", listOf(
            CharRot(spineForward * 0.5f, 1f, 0f, 0f),
            CharRot(spineTwist * 0.6f, 0f, 1f, 0f)
        ))
        applyCharRotation(tm, "spine_02", listOf(
            CharRot(spineForward * 0.5f + breath * 1.5f, 1f, 0f, 0f),
            CharRot(spineTwist * 0.4f, 0f, 1f, 0f)
        ))
        applyCharRotation(tm, "spine_03", listOf(
            CharRot(breath * 1.2f, 1f, 0f, 0f)
        ))

        // Neck & Head (expressions, curious tilt, reading look-down, talking nod)
        val headPitch = when {
            isSleeping -> 6f
            action == CompanionAction.READ_BOOK && !isWalking -> 22f
            isTalking -> sin(t * 12f) * 4.5f
            else -> sin(t * 1.5f) * 2.5f
        }
        val headTiltZ = when {
            isSleeping -> 12f
            mood == CompanionMood.CURIOUS || mood == CompanionMood.CONFUSED -> 11f
            mood == CompanionMood.SHY -> 7f
            mood == CompanionMood.HAPPY -> sin(t * 3.2f) * 5f
            else -> sin(t * 0.8f) * 2.5f
        }
        val headYaw = when {
            isSleeping -> -14f
            mood == CompanionMood.SHY -> 12f
            !isWalking -> sin(t * 0.65f) * 10f
            else -> 0f
        }
        applyCharRotation(tm, "neck_01", listOf(
            CharRot(headPitch * 0.35f, 1f, 0f, 0f),
            CharRot(headYaw * 0.35f, 0f, 1f, 0f)
        ))
        applyCharRotation(tm, "head", listOf(
            CharRot(headPitch * 0.65f, 1f, 0f, 0f),
            CharRot(headYaw * 0.65f, 0f, 1f, 0f),
            CharRot(headTiltZ, 0f, 0f, 1f)
        ))

        // Arms: T-pose rest (upperarm_l rotated -70 deg around Z, upperarm_r rotated +70 deg around Z)
        val leftArmSwingX = when {
            isSleeping -> 4f
            isWalking -> walkSwing * 28f // opposite to thigh_l (-walkSwing)
            mood == CompanionMood.EXCITED -> -22f + sin(t * 6.5f) * 18f
            else -> sin(t * 1.7f) * 3.5f
        }
        val leftElbowX = when {
            isSleeping -> -10f
            isWalking -> -18f - abs(walkSwing) * 12f
            else -> -12f
        }
        applyCharRotation(tm, "clavicle_l", listOf(CharRot(-4f, 0f, 0f, 1f)))
        applyCharRotation(tm, "upperarm_l", listOf(
            CharRot(-70f, 0f, 0f, 1f),
            CharRot(leftArmSwingX, 1f, 0f, 0f)
        ))
        applyCharRotation(tm, "lowerarm_l", listOf(
            CharRot(leftElbowX, 1f, 0f, 0f)
        ))

        // Right arm: carries held object, winds music box, or swings opposite to right leg
        val rightArmDownZ: Float
        val rightArmSwingX: Float
        val rightElbowX: Float
        val rightHandRoll: Float
        when {
            isHolding -> {
                // Raised gently forward to hold/carry the picked-up object
                rightArmDownZ = 60f
                rightArmSwingX = -34f + (if (isWalking) walkCos * 4f else sin(t * 2f) * 3f)
                rightElbowX = -62f
                rightHandRoll = 12f
            }
            action == CompanionAction.USE_MUSIC_BOX && !isWalking -> {
                // Reaches out toward the music box key and winds gently
                rightArmDownZ = 54f
                rightArmSwingX = -46f + sin(t * 4.5f) * 7f
                rightElbowX = -44f + cos(t * 4.5f) * 8f
                rightHandRoll = sin(t * 4.5f) * 15f
            }
            isSleeping -> {
                rightArmDownZ = 76f
                rightArmSwingX = 4f
                rightElbowX = -12f
                rightHandRoll = 0f
            }
            isWalking -> {
                rightArmDownZ = 70f
                rightArmSwingX = -walkSwing * 28f
                rightElbowX = -18f - abs(walkSwing) * 12f
                rightHandRoll = 0f
            }
            mood == CompanionMood.EXCITED -> {
                rightArmDownZ = 56f
                rightArmSwingX = -24f - sin(t * 6.5f) * 18f
                rightElbowX = -28f
                rightHandRoll = 0f
            }
            else -> {
                rightArmDownZ = 70f
                rightArmSwingX = -sin(t * 1.7f) * 3.5f
                rightElbowX = -12f
                rightHandRoll = 0f
            }
        }
        applyCharRotation(tm, "clavicle_r", listOf(CharRot(4f, 0f, 0f, 1f)))
        applyCharRotation(tm, "upperarm_r", listOf(
            CharRot(rightArmDownZ, 0f, 0f, 1f),
            CharRot(rightArmSwingX, 1f, 0f, 0f)
        ))
        applyCharRotation(tm, "lowerarm_r", listOf(
            CharRot(rightElbowX, 1f, 0f, 0f)
        ))
        applyCharRotation(tm, "hand_r", listOf(
            CharRot(rightHandRoll, 0f, 1f, 0f)
        ))

        // Legs: opposite-phase thigh swing + backward calf bend on back-swing
        if (isSleeping) {
            applyCharRotation(tm, "thigh_l", listOf(CharRot(-4f, 1f, 0f, 0f), CharRot(-4f, 0f, 0f, 1f)))
            applyCharRotation(tm, "calf_l", listOf(CharRot(10f, 1f, 0f, 0f)))
            applyCharRotation(tm, "thigh_r", listOf(CharRot(-4f, 1f, 0f, 0f), CharRot(4f, 0f, 0f, 1f)))
            applyCharRotation(tm, "calf_r", listOf(CharRot(12f, 1f, 0f, 0f)))
        } else if (isWalking) {
            val lThighX = -walkSwing * 30f // negative X swings leg forward
            val rThighX = walkSwing * 30f
            // Bend knee backward (+X) on back-swing and lift phase
            val lKneeX = (maxOf(0f, walkSwing) * 44f + maxOf(0f, -walkCos) * 22f).coerceIn(0f, 58f)
            val rKneeX = (maxOf(0f, -walkSwing) * 44f + maxOf(0f, walkCos) * 22f).coerceIn(0f, 58f)
            applyCharRotation(tm, "thigh_l", listOf(CharRot(lThighX, 1f, 0f, 0f)))
            applyCharRotation(tm, "calf_l", listOf(CharRot(lKneeX, 1f, 0f, 0f)))
            applyCharRotation(tm, "foot_l", listOf(CharRot(-lKneeX * 0.35f, 1f, 0f, 0f)))

            applyCharRotation(tm, "thigh_r", listOf(CharRot(rThighX, 1f, 0f, 0f)))
            applyCharRotation(tm, "calf_r", listOf(CharRot(rKneeX, 1f, 0f, 0f)))
            applyCharRotation(tm, "foot_r", listOf(CharRot(-rKneeX * 0.35f, 1f, 0f, 0f)))
        } else {
            applyCharRotation(tm, "thigh_l", listOf(CharRot(0f, 1f, 0f, 0f)))
            applyCharRotation(tm, "calf_l", listOf(CharRot(2f, 1f, 0f, 0f)))
            applyCharRotation(tm, "foot_l", listOf(CharRot(0f, 1f, 0f, 0f)))

            applyCharRotation(tm, "thigh_r", listOf(CharRot(0f, 1f, 0f, 0f)))
            applyCharRotation(tm, "calf_r", listOf(CharRot(2f, 1f, 0f, 0f)))
            applyCharRotation(tm, "foot_r", listOf(CharRot(0f, 1f, 0f, 0f)))
        }
    }

    private data class CharRot(val angleDeg: Float, val ax: Float, val ay: Float, val az: Float)

    /**
     * Applies one or more character-space rotations relative to a bone's cached rest matrix.
     */
    private fun applyCharRotation(tm: TransformManager, boneName: String, rotations: List<CharRot>) {
        val bone = rig.bones[boneName] ?: return
        val inst = tm.getInstance(bone.entity)
        if (inst == 0) return

        val qChar = FloatArray(16)
        Matrix.setIdentityM(qChar, 0)
        val tmp = FloatArray(16)
        val step = FloatArray(16)
        for (r in rotations) {
            if (abs(r.angleDeg) < 0.01f) continue
            Matrix.setRotateM(step, 0, r.angleDeg, r.ax, r.ay, r.az)
            Matrix.multiplyMM(tmp, 0, step, 0, qChar, 0)
            System.arraycopy(tmp, 0, qChar, 0, 16)
        }

        // Convert character-space rotation into local bone space: R_inv * qChar * R
        val qr = FloatArray(16)
        val qLocal = FloatArray(16)
        val finalM = FloatArray(16)
        Matrix.multiplyMM(qr, 0, qChar, 0, bone.restCharRot, 0)
        Matrix.multiplyMM(qLocal, 0, bone.restCharRotInv, 0, qr, 0)
        Matrix.multiplyMM(finalM, 0, bone.restLocal, 0, qLocal, 0)
        tm.setTransform(inst, finalM)
    }

    private fun animateSimpleChibiNodes(tm: TransformManager, t: Float, isSleeping: Boolean) {
        if (rig.chibiHeadNode != 0) {
            val hInst = tm.getInstance(rig.chibiHeadNode)
            if (hInst != 0) {
                val tiltZ = if (mood == CompanionMood.CURIOUS || mood == CompanionMood.CONFUSED) 11f else 0f
                val nodX = if (isTalking) sin(t * 14f) * 4.5f else sin(t * 1.6f) * 2.5f
                val hm = FloatArray(16)
                Matrix.setIdentityM(hm, 0)
                Matrix.translateM(hm, 0, 0f, 0.88f, 0f)
                Matrix.rotateM(hm, 0, nodX, 1f, 0f, 0f)
                Matrix.rotateM(hm, 0, tiltZ, 0f, 0f, 1f)
                tm.setTransform(hInst, hm)
            }
        }
        val armSwing = if (isWalking) sin(walkPhase) * 24f else sin(t * 1.8f) * 4f
        if (rig.chibiLeftArmNode != 0) {
            val inst = tm.getInstance(rig.chibiLeftArmNode)
            if (inst != 0) {
                val m = FloatArray(16)
                Matrix.setIdentityM(m, 0)
                Matrix.translateM(m, 0, -0.15f, 0.53f, 0f)
                Matrix.rotateM(m, 0, -armSwing, 1f, 0f, 0f)
                Matrix.rotateM(m, 0, -10f, 0f, 0f, 1f)
                tm.setTransform(inst, m)
            }
        }
        if (rig.chibiRightArmNode != 0) {
            val inst = tm.getInstance(rig.chibiRightArmNode)
            if (inst != 0) {
                val m = FloatArray(16)
                Matrix.setIdentityM(m, 0)
                Matrix.translateM(m, 0, 0.15f, 0.53f, 0f)
                Matrix.rotateM(m, 0, if (holdingObjectId != null) -55f else armSwing, 1f, 0f, 0f)
                Matrix.rotateM(m, 0, 10f, 0f, 0f, 1f)
                tm.setTransform(inst, m)
            }
        }
        val blinkPhase = t % 3.6f
        val blinkY = if (isSleeping || blinkPhase > 3.45f) 0.15f else 1f
        listOf(rig.chibiEyeLeftNode to -0.105f, rig.chibiEyeRightNode to 0.105f).forEach { (node, x) ->
            if (node != 0) {
                val inst = tm.getInstance(node)
                if (inst != 0) {
                    val m = FloatArray(16)
                    Matrix.setIdentityM(m, 0)
                    Matrix.translateM(m, 0, x, 0f, 0.235f)
                    Matrix.scaleM(m, 0, 1f, blinkY, 1f)
                    tm.setTransform(inst, m)
                }
            }
        }
    }

    private fun animateProps(t: Float) {
        val tm = engine.transformManager
        val heldId = holdingObjectId
        var heldWorldX: Float? = null
        var heldWorldY: Float? = null
        var heldWorldZ: Float? = null

        if (heldId != null) {
            val handBone = rig.bones["hand_r"]
            if (handBone != null) {
                val inst = tm.getInstance(handBone.entity)
                if (inst != 0) {
                    val hm = FloatArray(16)
                    tm.getWorldTransform(inst, hm)
                    val yawRad = companionYawDeg * (PI.toFloat() / 180f)
                    heldWorldX = hm[12] + sin(yawRad) * 0.05f
                    heldWorldY = (hm[13] - 0.06f).coerceAtLeast(0.15f)
                    heldWorldZ = hm[14] + cos(yawRad) * 0.05f
                }
            }
            if (heldWorldX == null) {
                val yawRad = companionYawDeg * (PI.toFloat() / 180f)
                heldWorldX = companionX + sin(yawRad) * 0.34f - cos(yawRad) * 0.14f
                heldWorldY = 0.78f
                heldWorldZ = companionZ + cos(yawRad) * 0.34f + sin(yawRad) * 0.14f
            }
        }

        renderedObjects.forEach { obj ->
            val asset = propAssets[obj.id] ?: return@forEach
            if (obj.id == heldId && heldWorldX != null && heldWorldY != null && heldWorldZ != null) {
                placePropTransform(asset, heldWorldX, heldWorldY, heldWorldZ, companionYawDeg)
            } else {
                val lift = if (obj.id == "music_box" && action == CompanionAction.USE_MUSIC_BOX && !isWalking) {
                    abs(sin(t * 5.0f)) * 0.025f
                } else 0f
                placePropTransform(asset, obj.posX, lift, obj.posZ, 0f)
            }
        }
    }

    private fun projectHeadToScreen() {
        val w = viewportWidth.toFloat()
        val h = viewportHeight.toFloat()
        if (w <= 1f || h <= 1f) {
            onHeadScreenProjected(null)
            return
        }

        val cx = cameraTarget[0] + orbitDistance * cos(orbitPitchRad) * sin(orbitYawRad)
        val cy = cameraTarget[1] + orbitDistance * sin(orbitPitchRad)
        val cz = cameraTarget[2] + orbitDistance * cos(orbitPitchRad) * cos(orbitYawRad)

        val viewM = FloatArray(16)
        val projM = FloatArray(16)
        val vpM = FloatArray(16)
        Matrix.setLookAtM(viewM, 0, cx, cy, cz, cameraTarget[0], cameraTarget[1], cameraTarget[2], 0f, 1f, 0f)
        Matrix.perspectiveM(projM, 0, 42f, w / h, 0.1f, 45f)
        Matrix.multiplyMM(vpM, 0, projM, 0, viewM, 0)

        val isSleeping = action == CompanionAction.SLEEP_ON_BED && !isWalking
        val headX = if (isSleeping) bedPosX else companionX
        val headY = if (isSleeping) 0.72f else charHeadHeightLocal
        val headZ = if (isSleeping) bedPosZ - 0.45f else companionZ

        val worldPos = floatArrayOf(headX, headY, headZ, 1f)
        val clip = FloatArray(4)
        Matrix.multiplyMV(clip, 0, vpM, 0, worldPos, 0)
        if (clip[3] <= 0.001f) {
            onHeadScreenProjected(null)
            return
        }
        val ndcX = clip[0] / clip[3]
        val ndcY = clip[1] / clip[3]
        val sx = (ndcX * 0.5f + 0.5f) * w
        val sy = (1f - (ndcY * 0.5f + 0.5f)) * h
        onHeadScreenProjected(Offset(sx, sy))
    }

    private fun handleTouchEvent(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                lastTouchX = event.x
                lastTouchY = event.y
                downTouchX = event.x
                downTouchY = event.y
                isDragging = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    prevPinchDist = pointerDist(event)
                    prevTwoFingerMidX = (event.getX(0) + event.getX(1)) * 0.5f
                    prevTwoFingerMidY = (event.getY(0) + event.getY(1)) * 0.5f
                    isDragging = true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    // Simultaneous pinch-to-zoom AND 2-finger free pan across the world
                    val dist = pointerDist(event)
                    if (prevPinchDist > 1f) {
                        val delta = (prevPinchDist - dist) * 0.0085f
                        orbitDistance = (orbitDistance + delta).coerceIn(1.6f, 11.5f)
                    }
                    prevPinchDist = dist

                    val midX = (event.getX(0) + event.getX(1)) * 0.5f
                    val midY = (event.getY(0) + event.getY(1)) * 0.5f
                    val panDx = midX - prevTwoFingerMidX
                    val panDy = midY - prevTwoFingerMidY
                    if (abs(panDx) > 0.5f || abs(panDy) > 0.5f) {
                        if (followChibi) {
                            followChibi = false
                            onFollowModeChanged(false)
                        }
                        val panSpeed = orbitDistance * 0.0018f
                        val rightX = cos(orbitYawRad)
                        val rightZ = -sin(orbitYawRad)
                        val fwdX = -sin(orbitYawRad)
                        val fwdZ = -cos(orbitYawRad)
                        cameraTarget[0] = (cameraTarget[0] - rightX * panDx * panSpeed + fwdX * panDy * panSpeed)
                            .coerceIn(-7.5f, 7.5f)
                        cameraTarget[2] = (cameraTarget[2] - rightZ * panDx * panSpeed + fwdZ * panDy * panSpeed)
                            .coerceIn(-7.5f, 7.5f)
                    }
                    prevTwoFingerMidX = midX
                    prevTwoFingerMidY = midY
                    isDragging = true
                } else {
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        val dx = event.getX(idx) - lastTouchX
                        val dy = event.getY(idx) - lastTouchY
                        if (abs(event.getX(idx) - downTouchX) > 14f || abs(event.getY(idx) - downTouchY) > 14f) {
                            isDragging = true
                        }
                        if (isDragging) {
                            orbitYawRad -= dx * 0.0068f
                            orbitPitchRad = (orbitPitchRad + dy * 0.0055f).coerceIn(0.06f, 1.35f)
                        }
                        lastTouchX = event.getX(idx)
                        lastTouchY = event.getY(idx)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!isDragging && event.pointerCount == 1) {
                    handleSingleTap(event.x, event.y)
                }
                activePointerId = -1
                prevPinchDist = 0f
            }
            MotionEvent.ACTION_CANCEL -> {
                activePointerId = -1
                prevPinchDist = 0f
            }
        }
    }

    private fun handleSingleTap(sx: Float, sy: Float) {
        val hit = intersectFloorPlane(sx, sy) ?: return
        val (wx, wz) = hit
        val nearest = renderedObjects
            .filter { it.id != holdingObjectId }
            .minByOrNull { obj ->
                val dx = obj.posX - wx
                val dz = obj.posZ - wz
                dx * dx + dz * dz
            }
        if (nearest != null) {
            val dx = nearest.posX - wx
            val dz = nearest.posZ - wz
            if (sqrt(dx * dx + dz * dz) <= 0.72f) {
                onPropTapped(nearest.id)
            }
        }
    }

    private fun intersectFloorPlane(sx: Float, sy: Float): Pair<Float, Float>? {
        val w = viewportWidth.toFloat()
        val h = viewportHeight.toFloat()
        if (w <= 1f || h <= 1f) return null

        val cx = cameraTarget[0] + orbitDistance * cos(orbitPitchRad) * sin(orbitYawRad)
        val cy = cameraTarget[1] + orbitDistance * sin(orbitPitchRad)
        val cz = cameraTarget[2] + orbitDistance * cos(orbitPitchRad) * cos(orbitYawRad)

        val viewM = FloatArray(16)
        val projM = FloatArray(16)
        val vpM = FloatArray(16)
        val invVpM = FloatArray(16)
        Matrix.setLookAtM(viewM, 0, cx, cy, cz, cameraTarget[0], cameraTarget[1], cameraTarget[2], 0f, 1f, 0f)
        Matrix.perspectiveM(projM, 0, 42f, w / h, 0.1f, 45f)
        Matrix.multiplyMM(vpM, 0, projM, 0, viewM, 0)
        if (!Matrix.invertM(invVpM, 0, vpM, 0)) return null

        val ndcX = (2f * sx / w) - 1f
        val ndcY = 1f - (2f * sy / h)
        val nearWorld = FloatArray(4)
        val farWorld = FloatArray(4)
        Matrix.multiplyMV(nearWorld, 0, invVpM, 0, floatArrayOf(ndcX, ndcY, -1f, 1f), 0)
        Matrix.multiplyMV(farWorld, 0, invVpM, 0, floatArrayOf(ndcX, ndcY, 1f, 1f), 0)
        if (abs(nearWorld[3]) < 1e-5f || abs(farWorld[3]) < 1e-5f) return null

        val nx = nearWorld[0] / nearWorld[3]
        val ny = nearWorld[1] / nearWorld[3]
        val nz = nearWorld[2] / nearWorld[3]
        val fx = farWorld[0] / farWorld[3]
        val fy = farWorld[1] / farWorld[3]
        val fz = farWorld[2] / farWorld[3]

        val dy = fy - ny
        if (abs(dy) < 1e-5f) return null
        val t = -ny / dy
        if (t <= 0f) return null
        return (nx + (fx - nx) * t) to (nz + (fz - nz) * t)
    }

    private fun pointerDist(e: MotionEvent): Float {
        if (e.pointerCount < 2) return 0f
        val dx = e.getX(0) - e.getX(1)
        val dy = e.getY(0) - e.getY(1)
        return sqrt(dx * dx + dy * dy)
    }
}
