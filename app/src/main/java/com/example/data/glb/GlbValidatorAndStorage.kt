package com.example.data.glb

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.example.domain.GlbImportResult
import com.example.domain.GlbInspectionSummary
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Validates user-selected .glb models from free model sites before loading into Filament:
 * - File size <= 25 MB
 * - Valid glTF 2.0 binary magic & chunk layout
 * - Triangle count <= 150,000
 * - Max single texture dimension <= 2048px
 * - Total estimated decoded RGBA texture memory <= 64 MB
 */
object GlbValidatorAndStorage {

    const val MAX_FILE_BYTES = 25L * 1024L * 1024L
    const val MAX_TRIANGLES = 150_000
    const val MAX_TEXTURE_DIM = 2048
    const val MAX_DECODED_TEXTURE_RAM_BYTES = 64L * 1024L * 1024L

    private const val GLTF_MAGIC = 0x46546C67 // "glTF"
    private const val CHUNK_JSON = 0x4E4F534A // "JSON"
    private const val CHUNK_BIN = 0x004E4942  // "BIN\0"

    private val EXPECTED_CHIBI_NODES = setOf("head", "body", "left_arm", "right_arm")
    private val EXPECTED_HUMANOID_BONES = setOf("pelvis", "spine_01", "head", "upperarm_l", "upperarm_r", "thigh_l", "thigh_r")

    fun importAndValidate(context: Context, uri: Uri): GlbImportResult {
        return try {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_FILE_BYTES) {
                        return GlbImportResult.Rejected(
                            "GLB file exceeds 25 MB limit. Choose a lighter model."
                        )
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: return GlbImportResult.Rejected("Could not open the selected file.")

            val summary = inspectGlbBytes(rawBytes)
                ?: return GlbImportResult.Rejected("Not a valid binary glTF 2.0 (.glb) file.")

            if (summary.triangleCount > MAX_TRIANGLES) {
                return GlbImportResult.Rejected(
                    "Model has ${summary.triangleCount} triangles (limit: $MAX_TRIANGLES)."
                )
            }
            if (summary.maxTextureDimension > MAX_TEXTURE_DIM) {
                return GlbImportResult.Rejected(
                    "Texture ${summary.maxTextureDimension}px exceeds ${MAX_TEXTURE_DIM}px mobile limit."
                )
            }
            if (summary.estimatedTextureBytes > MAX_DECODED_TEXTURE_RAM_BYTES) {
                val mb = summary.estimatedTextureBytes / (1024 * 1024)
                return GlbImportResult.Rejected(
                    "Decoded textures use ~${mb} MB RAM (limit: 64 MB)."
                )
            }

            val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
            val destFile = File(modelsDir, "imported_chibi.glb")
            destFile.writeBytes(rawBytes)

            GlbImportResult.Success(destFile.absolutePath, summary)
        } catch (e: Exception) {
            GlbImportResult.Rejected(e.localizedMessage ?: "Failed to inspect GLB file.")
        }
    }

    fun inspectGlbBytes(bytes: ByteArray): GlbInspectionSummary? {
        if (bytes.size < 20) return null
        val header = ByteBuffer.wrap(bytes, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
        val magic = header.int
        val version = header.int
        val declaredLen = header.int
        if (magic != GLTF_MAGIC || version != 2 || declaredLen <= 20 || declaredLen > bytes.size) {
            return null
        }

        var offset = 12
        var jsonString: String? = null
        var binOffset = -1
        var binLength = 0

        while (offset + 8 <= declaredLen) {
            val ch = ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN)
            val chunkLen = ch.int
            val chunkType = ch.int
            offset += 8
            if (chunkLen < 0 || offset + chunkLen > declaredLen) return null

            when (chunkType) {
                CHUNK_JSON -> if (jsonString == null) {
                    jsonString = String(bytes, offset, chunkLen, Charsets.UTF_8)
                }
                CHUNK_BIN -> if (binOffset == -1) {
                    binOffset = offset
                    binLength = chunkLen
                }
            }
            offset += chunkLen
        }

        val root = try {
            JSONObject(jsonString ?: return null)
        } catch (_: Exception) {
            return null
        }

        val accessors = root.optJSONArray("accessors")
        val bufferViews = root.optJSONArray("bufferViews")
        val meshes = root.optJSONArray("meshes")

        var totalTriangles = 0L
        if (meshes != null && accessors != null) {
            for (m in 0 until meshes.length()) {
                val prims = meshes.optJSONObject(m)?.optJSONArray("primitives") ?: continue
                for (p in 0 until prims.length()) {
                    val prim = prims.optJSONObject(p) ?: continue
                    val mode = prim.optInt("mode", 4)
                    if (mode != 4) continue // TRIANGLES
                    val idxAcc = prim.optInt("indices", -1)
                    val vertCount = if (idxAcc in 0 until accessors.length()) {
                        accessors.optJSONObject(idxAcc)?.optInt("count", 0) ?: 0
                    } else {
                        val posAcc = prim.optJSONObject("attributes")?.optInt("POSITION", -1) ?: -1
                        if (posAcc in 0 until accessors.length()) {
                            accessors.optJSONObject(posAcc)?.optInt("count", 0) ?: 0
                        } else 0
                    }
                    totalTriangles += vertCount / 3
                }
            }
        }

        var maxTexDim = 0
        var totalDecodedBytes = 0L
        val images = root.optJSONArray("images")
        if (images != null) {
            for (i in 0 until images.length()) {
                val img = images.optJSONObject(i) ?: continue
                val imgBytes: ByteArray? = when {
                    img.has("bufferView") && bufferViews != null && binOffset >= 0 -> {
                        val bvIdx = img.optInt("bufferView", -1)
                        val bv = if (bvIdx in 0 until bufferViews.length()) bufferViews.optJSONObject(bvIdx) else null
                        if (bv != null) {
                            val bvOff = bv.optInt("byteOffset", 0)
                            val bvLen = bv.optInt("byteLength", 0)
                            if (bvOff >= 0 && bvLen > 0 && bvOff + bvLen <= binLength) {
                                bytes.copyOfRange(binOffset + bvOff, binOffset + bvOff + bvLen)
                            } else null
                        } else null
                    }
                    img.has("uri") -> {
                        val uri = img.optString("uri")
                        val comma = uri.indexOf(',')
                        if (uri.startsWith("data:") && comma > 0) {
                            runCatching { Base64.decode(uri.substring(comma + 1), Base64.DEFAULT) }.getOrNull()
                        } else null
                    }
                    else -> null
                }

                if (imgBytes != null) {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size, opts)
                    if (opts.outWidth > 0 && opts.outHeight > 0) {
                        maxTexDim = maxOf(maxTexDim, opts.outWidth, opts.outHeight)
                        totalDecodedBytes += opts.outWidth.toLong() * opts.outHeight.toLong() * 4L
                    }
                }
            }
        }

        val nodeNames = mutableSetOf<String>()
        val nodes = root.optJSONArray("nodes")
        if (nodes != null) {
            for (n in 0 until nodes.length()) {
                nodes.optJSONObject(n)?.optString("name")?.lowercase()?.let { nodeNames.add(it) }
            }
        }

        return GlbInspectionSummary(
            fileSizeBytes = bytes.size.toLong(),
            triangleCount = totalTriangles.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            maxTextureDimension = maxTexDim,
            estimatedTextureBytes = totalDecodedBytes,
            hasNamedChibiNodes = EXPECTED_CHIBI_NODES.all { it in nodeNames } ||
                EXPECTED_HUMANOID_BONES.all { it in nodeNames }
        )
    }

    fun formatSummary(summary: GlbInspectionSummary): String {
        val tris = "%,d".format(summary.triangleCount)
        val texInfo = if (summary.maxTextureDimension > 0) {
            val mb = (summary.estimatedTextureBytes / (1024f * 1024f))
            "tex ${summary.maxTextureDimension}px (%.1f MB RAM)".format(mb)
        } else {
            "vertex colors"
        }
        val rigInfo = if (summary.hasNamedChibiNodes) "chibi rig" else "pose fallback"
        return "$tris tris • $texInfo • $rigInfo"
    }
}
