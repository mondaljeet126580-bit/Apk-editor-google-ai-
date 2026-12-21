package com.example.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reusable cached merged APK template for blazing-fast batch cloning.
 *
 * Contains all merged base.apk + arm64-v8a / resource split entries EXCEPT AndroidManifest.xml
 * and META-INF signatures. Every clone stamps a freshly patched AndroidManifest.xml onto a raw
 * byte-copy of the template body with ZERO re-compression of the ~5,500 existing entries,
 * preserving exact 4-byte resources.arsc alignment and optional 16KB .so alignment.
 */
data class CachedApkTemplate(
  val templateFile: File,
  val entriesBodyEndOffset: Long,
  val centralDirectoryBytes: ByteArray,
  val templateEntryCount: Int,
  val originalManifestBytes: ByteArray,
  val originalPackageName: String,
  val canCompressNativeLibs: Boolean,
  val sourceSignatureKey: String,
)

object FastBatchCloneEngine {
  private const val RESOURCE_ALIGNMENT_BYTES = 4
  private const val NATIVE_LIB_ALIGNMENT_BYTES = 16384
  private const val SIG_LFH = 0x04034b50
  private const val SIG_CDH = 0x02014b50
  private const val SIG_EOCD = 0x06054b50

  private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
    var bytesWritten: Long = 0L
      private set

    override fun write(b: Int) {
      out.write(b)
      bytesWritten += 1L
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
      out.write(b, off, len)
      bytesWritten += len.toLong()
    }
  }

  /**
   * Generates a valid, unique lowercase Android package name for a clone number
   * (e.g., com.microsoft.bing + 21 -> com.microsoft.bingc21), checking PackageManager
   * and [reservedPackages] to avoid collisions with existing apps or earlier clones.
   */
  fun generateUniquePackageName(
    context: Context,
    basePackageName: String,
    cloneNumber: Int,
    reservedPackages: Set<String> = emptySet(),
  ): String {
    return generateUniquePackageNameWithCheck(
      basePackageName = basePackageName,
      cloneNumber = cloneNumber,
      isTaken = { candidate ->
        candidate in reservedPackages || isPackageInstalled(context, candidate)
      },
    )
  }

  /**
   * Validates an Android package name strictly: lowercase letters, digits, underscores, dots;
   * at least 2 segments; no segment starting with a digit or underscore.
   * Returns null if valid, or a user-facing error message explaining what is wrong.
   */
  fun validatePackageName(packageName: String): String? {
    val trimmed = packageName.trim()
    if (trimmed.isEmpty()) return "Package name cannot be empty."
    if (trimmed.length > 255) return "Package name is too long (max 255 characters)."
    if (trimmed.any { it.isUpperCase() }) return "Package name must be strictly lowercase."
    if (trimmed.startsWith('.') || trimmed.endsWith('.') || trimmed.contains("..")) {
      return "Package name cannot start/end with a dot or contain consecutive dots."
    }
    val segments = trimmed.split('.')
    if (segments.size < 2) return "Package name must contain at least two dot-separated segments."
    for (seg in segments) {
      if (seg.isEmpty()) return "Package name segments cannot be empty."
      if (!seg.first().isLetter()) {
        return "Segment '$seg' must start with a lowercase letter (a-z)."
      }
      if (!seg.all { (it in 'a'..'z') || (it in '0'..'9') || it == '_' }) {
        return "Segment '$seg' may only contain lowercase letters, digits, and underscores."
      }
    }
    return null
  }

  internal fun sanitizePackageSegment(raw: String, fallback: String): String {
    val cleaned = raw.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_]"), "")
    if (cleaned.isEmpty()) return fallback
    return if (cleaned.first().isLetter()) cleaned else "a$cleaned"
  }

  internal fun generateUniquePackageNameWithCheck(
    basePackageName: String,
    cloneNumber: Int,
    isTaken: (String) -> Boolean,
  ): String {
    val segments =
      basePackageName
        .lowercase(Locale.ROOT)
        .split('.')
        .mapNotNull { seg ->
          val cleaned = seg.replace(Regex("[^a-z0-9_]"), "")
          if (cleaned.isEmpty()) null else sanitizePackageSegment(cleaned, "app")
        }
        .toMutableList()

    if (segments.isEmpty()) {
      segments.add("com")
      segments.add("clone")
    } else if (segments.size < 2) {
      segments.add(0, "com")
    }

    val prefixPart = segments.dropLast(1).joinToString(".")
    val lastSeg = segments.last().take(24)
    val safeNumber = cloneNumber.coerceAtLeast(1)

    val primary = "$prefixPart.${lastSeg}c$safeNumber"
    if (!isTaken(primary)) return primary

    // Try deterministic single-letter suffixes first, then random lowercase suffixes
    for (ch in 'a'..'z') {
      val candidate = "$prefixPart.${lastSeg}c${safeNumber}$ch"
      if (!isTaken(candidate)) return candidate
    }
    repeat(50) {
      val rand = (1..3).map { ('a'..'z').random(Random) }.joinToString("")
      val candidate = "$prefixPart.${lastSeg}c${safeNumber}$rand"
      if (!isTaken(candidate)) return candidate
    }
    return "$prefixPart.${lastSeg}c${safeNumber}z${System.currentTimeMillis() % 10000}"
  }

  fun isPackageInstalled(context: Context, packageName: String): Boolean {
    return try {
      val pm = context.packageManager
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
      } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(packageName, 0)
      }
      true
    } catch (_: PackageManager.NameNotFoundException) {
      false
    } catch (_: Exception) {
      false
    }
  }

  /**
   * Builds a reusable merged template ZIP ONCE per batch session using fast
   * Deflater.DEFAULT_COMPRESSION, omitting AndroidManifest.xml and META-INF signatures,
   * keeping resources.arsc STORED + 4-byte aligned, keeping only arm64-v8a native libs
   * when available, and indexing the Central Directory for zero-recompression clone stamping.
   */
  suspend fun buildOrReuseTemplate(
    cacheDir: File,
    sourceApkFile: File,
    splitApkFiles: List<File>,
    existingTemplate: CachedApkTemplate? = null,
    onProgress: (String) -> Unit = {},
  ): CachedApkTemplate =
    withContext(Dispatchers.IO) {
      val hasArm64Libs = ApkEditorEngine.detectHasArm64Libs(sourceApkFile, splitApkFiles)
      val keptSplits =
        splitApkFiles.filter {
          it.exists() &&
            it.canRead() &&
            it.absolutePath != sourceApkFile.absolutePath &&
            !ApkEditorEngine.isUnusedAbiSplitFile(it, hasArm64Libs)
        }
      val signatureKey =
        buildString {
          append(sourceApkFile.absolutePath)
          append(':')
          append(sourceApkFile.lastModified())
          append(':')
          append(sourceApkFile.length())
          for (sf in keptSplits.sortedBy { it.name }) {
            append('|')
            append(sf.name)
            append(':')
            append(sf.length())
          }
        }

      if (
        existingTemplate != null &&
          existingTemplate.sourceSignatureKey == signatureKey &&
          existingTemplate.templateFile.exists() &&
          existingTemplate.templateFile.length() > 0L
      ) {
        return@withContext existingTemplate
      }

      val templateDir = File(cacheDir, "batch_templates").apply { mkdirs() }
      val templateFile = File(templateDir, "merged_template_${signatureKey.hashCode().toUInt()}.apk")

      buildTemplateFileInternal(
        sourceApkFile = sourceApkFile,
        keptSplits = keptSplits,
        outputTemplateFile = templateFile,
        signatureKey = signatureKey,
        onProgress = onProgress,
      )
    }

  internal fun buildTemplateFileInternal(
    sourceApkFile: File,
    keptSplits: List<File>,
    outputTemplateFile: File,
    signatureKey: String,
    onProgress: (String) -> Unit = {},
  ): CachedApkTemplate {
    val hasArm64Libs = ApkEditorEngine.detectHasArm64Libs(sourceApkFile, keptSplits)
    var hasNativeLibs = false
    val existingDexIndices = HashSet<Int>()

    ZipFile(sourceApkFile).use { baseZip ->
      val baseEntries = baseZip.entries().toList()
      for (e in baseEntries) {
        val name = e.name
        if (name.endsWith(".so", ignoreCase = true) && !ApkEditorEngine.shouldSkipUnusedAbiEntry(name, hasArm64Libs)) {
          hasNativeLibs = true
        }
        parseDexIndex(name)?.let { existingDexIndices.add(it) }
      }
      for (sf in keptSplits) {
        try {
          ZipFile(sf).use { sz ->
            for (e in sz.entries().asSequence()) {
              val name = e.name
              if (name.endsWith(".so", ignoreCase = true) && !ApkEditorEngine.shouldSkipUnusedAbiEntry(name, hasArm64Libs)) {
                hasNativeLibs = true
              }
            }
          }
        } catch (_: Exception) {
        }
      }

      val manifestEntry =
        baseZip.getEntry("AndroidManifest.xml")
          ?: throw IllegalStateException("Base APK does not contain AndroidManifest.xml")
      val originalManifestBytes = baseZip.getInputStream(manifestEntry).use { it.readBytes() }
      val origParsed = AxmlParserAndPatcher.parseManifestInfo(originalManifestBytes)

      // Test whether extractNativeLibs="true" can be safely applied to this APK's binary AXML
      val canCompressNativeLibs =
        if (!hasNativeLibs) {
          false
        } else {
          runCatching {
            val testPatched =
              AxmlParserAndPatcher.patch(
                originalManifestBytes,
                ManifestPatchSpec(
                  stripSplitFlags = true,
                  extractNativeLibsOverride = true,
                  stripUseEmbeddedDex = true,
                ),
              )
            val reparsed = AxmlParserAndPatcher.parseManifestInfo(testPatched)
            reparsed.extractNativeLibs == true &&
              (origParsed.packageName.isBlank() || reparsed.packageName == origParsed.packageName)
          }.getOrDefault(false)
        }

      val countingStream =
        CountingOutputStream(BufferedOutputStream(FileOutputStream(outputTemplateFile), 128 * 1024))
      ZipOutputStream(countingStream).use { zos ->
        // Use fast DEFAULT_COMPRESSION so initial template build is 3-4x faster than level 9
        zos.setLevel(Deflater.DEFAULT_COMPRESSION)
        val writtenPaths = HashSet<String>()

        // 1. Base APK entries (excluding AndroidManifest.xml and META-INF signatures)
        for ((index, entry) in baseEntries.withIndex()) {
          val path = entry.name
          if (index % 150 == 0) {
            onProgress("Building reusable cache (${index + 1}/${baseEntries.size})...")
          }
          if (path == "AndroidManifest.xml") continue
          if (ApkEditorEngine.isExcludedMetadataOrSignature(path)) continue
          if (ApkEditorEngine.shouldSkipUnusedAbiEntry(path, hasArm64Libs)) continue
          if (entry.isDirectory) continue
          if (!writtenPaths.add(path)) continue

          writeTemplateEntry(
            zos = zos,
            countingStream = countingStream,
            path = path,
            originalEntry = entry,
            canCompressNativeLibs = canCompressNativeLibs,
            openStream = { baseZip.getInputStream(entry) },
          )
        }

        // 2. Merge kept arm64-v8a / DPI / language / feature splits
        val orderedSplits =
          keptSplits.sortedBy { file ->
            val n = file.name.lowercase(Locale.ROOT)
            when {
              n.contains("arm64") -> 0
              n.contains("armeabi") -> 0
              n.contains("dpi") -> 1
              else -> 2
            }
          }

        for ((splitIdx, splitFile) in orderedSplits.withIndex()) {
          onProgress("Caching split ${splitIdx + 1}/${orderedSplits.size}: ${splitFile.name}...")
          ZipFile(splitFile).use { splitZip ->
            for (entry in splitZip.entries().asSequence()) {
              val rawPath = entry.name
              if (rawPath == "AndroidManifest.xml" || rawPath == "resources.arsc") continue
              if (ApkEditorEngine.isExcludedMetadataOrSignature(rawPath)) continue
              if (entry.isDirectory) continue
              if (ApkEditorEngine.shouldSkipUnusedAbiEntry(rawPath, hasArm64Libs)) continue

              val targetPath =
                if (rawPath.matches(Regex("^classes\\d*\\.dex$")) && rawPath in writtenPaths) {
                  val nextIdx = allocateNextDexIndex(existingDexIndices)
                  if (nextIdx == 1) "classes.dex" else "classes$nextIdx.dex"
                } else {
                  rawPath
                }

              if (!writtenPaths.add(targetPath)) continue
              parseDexIndex(targetPath)?.let { existingDexIndices.add(it) }

              writeTemplateEntry(
                zos = zos,
                countingStream = countingStream,
                path = targetPath,
                originalEntry = entry,
                canCompressNativeLibs = canCompressNativeLibs,
                openStream = { splitZip.getInputStream(entry) },
              )
            }
          }
        }
      }

      // Index template Central Directory for instant zero-recompression stamping
      val (cdOffset, cdBytes, entryCount) = readZipCentralDirectory(outputTemplateFile)
      return CachedApkTemplate(
        templateFile = outputTemplateFile,
        entriesBodyEndOffset = cdOffset,
        centralDirectoryBytes = cdBytes,
        templateEntryCount = entryCount,
        originalManifestBytes = originalManifestBytes,
        originalPackageName = origParsed.packageName,
        canCompressNativeLibs = canCompressNativeLibs,
        sourceSignatureKey = signatureKey,
      )
    }
  }

  /**
   * Produces a ready-to-sign clone APK in ~1–2 seconds by raw-copying the pre-merged template
   * payload verbatim (ZERO decompression/re-compression of ~5,500 entries), appending ONLY the
   * freshly patched AndroidManifest.xml, rebuilding Central Directory + EOCD, and signing with
   * apksig (V1 + V2 + V3).
   */
  suspend fun buildFastCloneFromTemplate(
    context: Context,
    template: CachedApkTemplate,
    cloneAppLabel: String,
    clonePackageName: String,
    outputSignedApk: File,
    signingOptions: SigningOptions = SigningOptions(),
    onProgress: (String) -> Unit = {},
  ): File =
    withContext(Dispatchers.IO) {
      val workDir = File(context.cacheDir, "batch_work").apply { mkdirs() }
      val unsignedCloneApk = File(workDir, "unsigned_${clonePackageName}_${System.currentTimeMillis()}.apk")
      try {
        onProgress("Patching manifest for $cloneAppLabel ($clonePackageName)...")
        stampCloneFromTemplateInternal(
          template = template,
          cloneAppLabel = cloneAppLabel,
          clonePackageName = clonePackageName,
          outputUnsignedApk = unsignedCloneApk,
        )

        onProgress("Signing $cloneAppLabel (V1 + V2 + V3)...")
        outputSignedApk.parentFile?.mkdirs()
        ApkSignerHelper.signApk(
          context = context,
          inputUnsignedApk = unsignedCloneApk,
          outputSignedApk = outputSignedApk,
          options = signingOptions,
        )
        outputSignedApk
      } finally {
        unsignedCloneApk.delete()
      }
    }

  /**
   * Pure binary ZIP appender:
   * 1) Raw-copies [0 .. template.entriesBodyEndOffset) from templateFile (preserving exact offsets
   *    and 4B/16KB alignment of resources.arsc and native libs without touching any compressed stream).
   * 2) Appends freshly patched AndroidManifest.xml (DEFLATED at DEFAULT_COMPRESSION).
   * 3) Appends cached Central Directory + new AndroidManifest.xml Central Directory header + EOCD.
   */
  internal fun stampCloneFromTemplateInternal(
    template: CachedApkTemplate,
    cloneAppLabel: String,
    clonePackageName: String,
    outputUnsignedApk: File,
  ) {
    val patchedManifest =
      AxmlParserAndPatcher.patch(
        template.originalManifestBytes,
        ManifestPatchSpec(
          packageName = clonePackageName,
          appLabel = cloneAppLabel,
          stripSplitFlags = true,
          extractNativeLibsOverride = if (template.canCompressNativeLibs) true else null,
          stripUseEmbeddedDex = true,
        ),
      )

    val manifestNameBytes = "AndroidManifest.xml".toByteArray(Charsets.UTF_8)
    val manifestCrc = CRC32().apply { update(patchedManifest) }.value
    val compressedManifest = deflateRaw(patchedManifest, Deflater.DEFAULT_COMPRESSION)
    val useDeflate = compressedManifest.size < patchedManifest.size
    val method = if (useDeflate) ZipEntry.DEFLATED else ZipEntry.STORED
    val payloadBytes = if (useDeflate) compressedManifest else patchedManifest

    val manifestLocalOffset = template.entriesBodyEndOffset

    BufferedOutputStream(FileOutputStream(outputUnsignedApk), 256 * 1024).use { out ->
      // 1. Raw-copy template entries body [0 .. entriesBodyEndOffset)
      BufferedInputStream(FileInputStream(template.templateFile), 256 * 1024).use { input ->
        var remaining = template.entriesBodyEndOffset
        val buffer = ByteArray(128 * 1024)
        while (remaining > 0L) {
          val toRead = minOf(buffer.size.toLong(), remaining).toInt()
          val read = input.read(buffer, 0, toRead)
          if (read <= 0) throw IllegalStateException("Unexpected EOF while copying template ZIP")
          out.write(buffer, 0, read)
          remaining -= read.toLong()
        }
      }

      // 2. Append Local File Header + payload for patched AndroidManifest.xml
      val lfh =
        ByteBuffer.allocate(30 + manifestNameBytes.size).order(ByteOrder.LITTLE_ENDIAN).apply {
          putInt(SIG_LFH)
          putShort(20.toShort()) // version needed to extract (2.0)
          putShort(0x0800.toShort()) // UTF-8 filename flag
          putShort(method.toShort())
          putShort(0.toShort()) // mod time
          putShort(0.toShort()) // mod date
          putInt(manifestCrc.toInt())
          putInt(payloadBytes.size)
          putInt(patchedManifest.size)
          putShort(manifestNameBytes.size.toShort())
          putShort(0.toShort()) // extra len
          put(manifestNameBytes)
        }.array()

      out.write(lfh)
      out.write(payloadBytes)

      val newCdOffset = manifestLocalOffset + lfh.size.toLong() + payloadBytes.size.toLong()

      // 3. Write cached Central Directory verbatim + append CDH for AndroidManifest.xml
      out.write(template.centralDirectoryBytes)

      val manifestCdh =
        ByteBuffer.allocate(46 + manifestNameBytes.size).order(ByteOrder.LITTLE_ENDIAN).apply {
          putInt(SIG_CDH)
          putShort(20.toShort()) // version made by
          putShort(20.toShort()) // version needed
          putShort(0x0800.toShort()) // UTF-8 flag
          putShort(method.toShort())
          putShort(0.toShort()) // mod time
          putShort(0.toShort()) // mod date
          putInt(manifestCrc.toInt())
          putInt(payloadBytes.size)
          putInt(patchedManifest.size)
          putShort(manifestNameBytes.size.toShort())
          putShort(0.toShort()) // extra len
          putShort(0.toShort()) // comment len
          putShort(0.toShort()) // disk start
          putShort(0.toShort()) // internal attrs
          putInt(0) // external attrs
          putInt(manifestLocalOffset.toInt())
          put(manifestNameBytes)
        }.array()

      out.write(manifestCdh)

      // 4. Write updated End of Central Directory (EOCD)
      val totalEntries = template.templateEntryCount + 1
      val totalCdSize = template.centralDirectoryBytes.size + manifestCdh.size
      val eocd =
        ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN).apply {
          putInt(SIG_EOCD)
          putShort(0.toShort()) // disk number
          putShort(0.toShort()) // start disk
          putShort(totalEntries.toShort())
          putShort(totalEntries.toShort())
          putInt(totalCdSize)
          putInt(newCdOffset.toInt())
          putShort(0.toShort()) // comment length
        }.array()

      out.write(eocd)
    }
  }

  private fun deflateRaw(input: ByteArray, level: Int): ByteArray {
    val deflater = Deflater(level, true) // nowrap = true for raw ZIP DEFLATE stream
    try {
      deflater.setInput(input)
      deflater.finish()
      val out = ByteArrayOutputStream(input.size)
      val buf = ByteArray(16 * 1024)
      while (!deflater.finished()) {
        val count = deflater.deflate(buf)
        if (count > 0) out.write(buf, 0, count) else break
      }
      return out.toByteArray()
    } finally {
      deflater.end()
    }
  }

  private fun readZipCentralDirectory(zipFile: File): Triple<Long, ByteArray, Int> {
    RandomAccessFile(zipFile, "r").use { raf ->
      val fileLen = raf.length()
      require(fileLen >= 22L) { "Template ZIP file is too small" }
      val maxSearch = minOf(fileLen, 65557L).toInt()
      val tailStart = fileLen - maxSearch
      val tail = ByteArray(maxSearch)
      raf.seek(tailStart)
      raf.readFully(tail)

      val buf = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
      var eocdRelPos = -1
      for (i in (maxSearch - 22) downTo 0) {
        if (buf.getInt(i) == SIG_EOCD) {
          val commentLen = buf.getShort(i + 20).toInt() and 0xFFFF
          if (i + 22 + commentLen == maxSearch) {
            eocdRelPos = i
            break
          }
        }
      }
      require(eocdRelPos >= 0) { "Could not locate EOCD in template ZIP" }

      val entryCount = buf.getShort(eocdRelPos + 10).toInt() and 0xFFFF
      val cdSize = buf.getInt(eocdRelPos + 12)
      val cdOffset = buf.getInt(eocdRelPos + 16).toLong() and 0xFFFFFFFFL
      require(cdOffset + cdSize <= fileLen) { "Corrupt Central Directory bounds in template ZIP" }

      val cdBytes = ByteArray(cdSize)
      raf.seek(cdOffset)
      raf.readFully(cdBytes)
      return Triple(cdOffset, cdBytes, entryCount)
    }
  }

  private fun writeTemplateEntry(
    zos: ZipOutputStream,
    countingStream: CountingOutputStream,
    path: String,
    originalEntry: ZipEntry,
    canCompressNativeLibs: Boolean,
    openStream: () -> InputStream,
  ) {
    val isResourcesArsc = path == "resources.arsc"
    val isNativeSo = path.endsWith(".so", ignoreCase = true)
    val isMedia = ApkEditorEngine.isAlreadyCompressedMedia(path)
    val isStoredPng = path.endsWith(".png", ignoreCase = true) && originalEntry.method == ZipEntry.STORED

    val shouldStore =
      when {
        isResourcesArsc -> true
        isNativeSo -> !canCompressNativeLibs
        isMedia -> true
        isStoredPng -> true
        else -> false
      }

    if (shouldStore) {
      val alignment = if (isNativeSo) NATIVE_LIB_ALIGNMENT_BYTES else RESOURCE_ALIGNMENT_BYTES
      val size: Long
      val crc: Long
      if (originalEntry.size >= 0L && originalEntry.crc >= 0L) {
        size = originalEntry.size
        crc = originalEntry.crc
      } else {
        val crcCalc = CRC32()
        var total = 0L
        val buf = ByteArray(64 * 1024)
        openStream().use { input ->
          while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            crcCalc.update(buf, 0, read)
            total += read.toLong()
          }
        }
        size = total
        crc = crcCalc.value
      }

      zos.flush()
      val currentOffset = countingStream.bytesWritten
      val nameBytesLen = path.toByteArray(Charsets.UTF_8).size
      val headerBase = currentOffset + 30L + nameBytesLen.toLong()
      val remainder = (headerBase % alignment).toInt()
      val paddingLen = if (remainder == 0) 0 else (alignment - remainder)

      val storedEntry =
        ZipEntry(path).apply {
          method = ZipEntry.STORED
          time = 0L
          this.size = size
          this.compressedSize = size
          this.crc = crc
          if (paddingLen > 0) {
            extra = ByteArray(paddingLen)
          }
        }
      zos.putNextEntry(storedEntry)
      openStream().use { input -> input.copyTo(zos, 64 * 1024) }
      zos.closeEntry()
      zos.flush()
    } else {
      val outEntry =
        ZipEntry(path).apply {
          method = ZipEntry.DEFLATED
          time = 0L
        }
      zos.putNextEntry(outEntry)
      openStream().use { input -> input.copyTo(zos, 64 * 1024) }
      zos.closeEntry()
    }
  }

  private fun parseDexIndex(path: String): Int? {
    if (path == "classes.dex") return 1
    val match = Regex("^classes(\\d+)\\.dex$").matchEntire(path) ?: return null
    return match.groupValues[1].toIntOrNull()
  }

  private fun allocateNextDexIndex(existing: MutableSet<Int>): Int {
    val nextIdx = (existing.maxOrNull() ?: 1) + 1
    existing.add(nextIdx)
    return nextIdx
  }
}
