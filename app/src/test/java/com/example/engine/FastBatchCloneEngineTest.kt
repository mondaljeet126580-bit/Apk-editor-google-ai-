package com.example.engine

import com.android.apksig.ApkVerifier
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FastBatchCloneEngineTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  @Test
  fun testUniquePackageNameGenerationAndCollisionAvoidance() {
    val installed = mutableSetOf("com.microsoft.bingc21", "com.microsoft.bingc21a")

    val pkg21 =
      FastBatchCloneEngine.generateUniquePackageNameWithCheck(
        basePackageName = "com.microsoft.bing",
        cloneNumber = 21,
        isTaken = { it in installed },
      )
    assertEquals("com.microsoft.bingc21b", pkg21)

    val pkg22 =
      FastBatchCloneEngine.generateUniquePackageNameWithCheck(
        basePackageName = "com.microsoft.bing",
        cloneNumber = 22,
        isTaken = { it in installed },
      )
    assertEquals("com.microsoft.bingc22", pkg22)
  }

  @Test
  fun testSanitizesInvalidSegmentsAndValidatesPackageNames() {
    val sanitized =
      FastBatchCloneEngine.generateUniquePackageNameWithCheck(
        basePackageName = "COM.123App._My-App..99",
        cloneNumber = 3,
        isTaken = { false },
      )
    assertEquals("com.a123app.a_myapp.a99c3", sanitized)
    assertNull(FastBatchCloneEngine.validatePackageName(sanitized))

    val singleSegment =
      FastBatchCloneEngine.generateUniquePackageNameWithCheck(
        basePackageName = "9Game",
        cloneNumber = 1,
        isTaken = { false },
      )
    assertEquals("com.a9gamec1", singleSegment)
    assertNull(FastBatchCloneEngine.validatePackageName(singleSegment))

    assertNotNull(FastBatchCloneEngine.validatePackageName("com.123.app"))
    assertNotNull(FastBatchCloneEngine.validatePackageName("Com.Example.App"))
    assertNotNull(FastBatchCloneEngine.validatePackageName("onlyonesegment"))
    assertNotNull(FastBatchCloneEngine.validatePackageName("com..bad"))
    assertNotNull(FastBatchCloneEngine.validatePackageName("com.bad-name.app"))
  }

  @Test
  fun testSmartAbiRetentionFor32BitOnlyAnd64BitApps() {
    val base32 = tempFolder.newFile("base32.apk")
    val armeabiSplit = tempFolder.newFile("split_config.armeabi_v7a.apk")
    val x86Split = tempFolder.newFile("split_config.x86.apk")
    val out32 = tempFolder.newFile("out32.apk")

    ZipOutputStream(FileOutputStream(base32)).use { zos ->
      zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
      zos.write(buildBingManifest())
      zos.closeEntry()
      zos.putNextEntry(ZipEntry("resources.arsc"))
      zos.write(ByteArray(128))
      zos.closeEntry()
    }
    ZipOutputStream(FileOutputStream(armeabiSplit)).use { zos ->
      writeRawStored(zos, "lib/armeabi-v7a/libapp32.so", ByteArray(2048) { (it % 7).toByte() })
    }
    ZipOutputStream(FileOutputStream(x86Split)).use { zos ->
      writeRawStored(zos, "lib/x86/libappx86.so", ByteArray(2048) { (it % 5).toByte() })
    }

    assertFalse(
      "32-bit-only app should detect hasArm64Libs=false",
      ApkEditorEngine.detectHasArm64Libs(base32, listOf(armeabiSplit, x86Split)),
    )
    assertFalse(
      "armeabi-v7a split must be KEPT for 32-bit-only app",
      ApkEditorEngine.isUnusedAbiSplitFile(armeabiSplit, hasArm64Libs = false),
    )
    assertTrue(
      "x86 split must always be stripped",
      ApkEditorEngine.isUnusedAbiSplitFile(x86Split, hasArm64Libs = false),
    )

    ApkEditorEngine.repackAndAlignApk(
      sourceApkFile = base32,
      splitApkFiles = listOf(armeabiSplit, x86Split),
      outputUnsignedApk = out32,
      request = ApkEditRequest(manifestPatch = ManifestPatchSpec(packageName = "com.microsoft.bingc9")),
    )
    ZipFile(out32).use { zip ->
      assertNotNull("lib/armeabi-v7a/libapp32.so MUST be retained", zip.getEntry("lib/armeabi-v7a/libapp32.so"))
      assertNull("lib/x86/libappx86.so MUST be stripped", zip.getEntry("lib/x86/libappx86.so"))
    }
  }

  @Test
  fun testReusableTemplateZeroRecompressionBatchCloningAndV1V2V3Signing() {
    val baseApk = tempFolder.newFile("base.apk")
    val arm64SplitApk = tempFolder.newFile("split_config.arm64_v8a.apk")
    val x86SplitApk = tempFolder.newFile("split_config.x86_64.apk")
    val dpiSplitApk = tempFolder.newFile("split_config.xxhdpi.apk")
    val templateFile = tempFolder.newFile("merged_template.apk")
    val keystoreFile = File(tempFolder.root, "batch_test_signing.p12")
    ApkSignerHelper.ensureKeystoreAtFile(keystoreFile)

    val fakeDexBytes = ("dex\n039\u0000" + "Lcom/microsoft/bing/MainActivity;".repeat(500)).toByteArray()
    val fakeArm64So = ByteArray(32 * 1024) { (it % 19).toByte() }
    val fakeArmeabiSo = ByteArray(16 * 1024) { (it % 11).toByte() }

    ZipOutputStream(FileOutputStream(baseApk)).use { zos ->
      zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
      zos.write(buildBingManifest())
      zos.closeEntry()

      zos.putNextEntry(ZipEntry("resources.arsc"))
      zos.write(ByteArray(300) { (it and 0xFF).toByte() })
      zos.closeEntry()

      writeRawStored(zos, "classes.dex", fakeDexBytes)
      writeRawStored(zos, "lib/armeabi-v7a/liblegacy.so", fakeArmeabiSo)
      zos.putNextEntry(ZipEntry("META-INF/CERT.RSA"))
      zos.write(ByteArray(48) { 0x33 })
      zos.closeEntry()
      zos.putNextEntry(ZipEntry("META-INF/MANIFEST.MF"))
      zos.write("Manifest-Version: 1.0\n".toByteArray())
      zos.closeEntry()
    }

    ZipOutputStream(FileOutputStream(arm64SplitApk)).use { zos ->
      writeRawStored(zos, "lib/arm64-v8a/libbing_native.so", fakeArm64So)
    }

    ZipOutputStream(FileOutputStream(x86SplitApk)).use { zos ->
      writeRawStored(zos, "lib/x86_64/libbing_native.so", fakeArm64So)
    }

    ZipOutputStream(FileOutputStream(dpiSplitApk)).use { zos ->
      writeRawStored(zos, "res/drawable-xxhdpi-v4/icon.webp", ByteArray(256) { 0x7A })
    }

    // Filter out unused x86_64 split just like buildOrReuseTemplate does
    val keptSplits =
      listOf(arm64SplitApk, x86SplitApk, dpiSplitApk).filter {
        !ApkEditorEngine.isUnusedAbiSplitFile(it)
      }
    assertEquals(2, keptSplits.size)

    // 1. Build reusable template ONCE
    val template =
      FastBatchCloneEngine.buildTemplateFileInternal(
        sourceApkFile = baseApk,
        keptSplits = keptSplits,
        outputTemplateFile = templateFile,
        signatureKey = "test-key",
      )

    assertTrue("Template should allow safe native lib compression", template.canCompressNativeLibs)
    assertEquals("com.microsoft.bing", template.originalPackageName)

    ZipFile(template.templateFile).use { tz ->
      assertNull("Template must omit AndroidManifest.xml", tz.getEntry("AndroidManifest.xml"))
      assertNull("Template must omit old signatures", tz.getEntry("META-INF/CERT.RSA"))
      assertNull("Template must omit armeabi-v7a", tz.getEntry("lib/armeabi-v7a/liblegacy.so"))
      assertNull("Template must omit x86_64", tz.getEntry("lib/x86_64/libbing_native.so"))
      assertNotNull("Template must contain resources.arsc", tz.getEntry("resources.arsc"))
      assertNotNull("Template must contain arm64-v8a lib", tz.getEntry("lib/arm64-v8a/libbing_native.so"))
      assertNotNull("Template must contain dpi split resource", tz.getEntry("res/drawable-xxhdpi-v4/icon.webp"))
    }

    // 2. Stamp 3 sequential clones (Bing21, Bing22, Bing23) from the SAME template without re-compressing
    for (num in 21..23) {
      val label = "Bing$num"
      val pkg = "com.microsoft.bingc$num"
      val unsignedClone = tempFolder.newFile("unsigned_$pkg.apk")
      val signedClone = tempFolder.newFile("signed_$pkg.apk")

      FastBatchCloneEngine.stampCloneFromTemplateInternal(
        template = template,
        cloneAppLabel = label,
        clonePackageName = pkg,
        outputUnsignedApk = unsignedClone,
      )

      ApkSignerHelper.signApkWithKeystore(
        keystoreFile = keystoreFile,
        inputUnsignedApk = unsignedClone,
        outputSignedApk = signedClone,
        options = SigningOptions(v1Enabled = true, v2Enabled = true, v3Enabled = true),
      )

      val verifyResult =
        ApkVerifier.Builder(signedClone).setMinCheckedPlatformVersion(23).build().verify()
      assertTrue("Clone $pkg failed verification: ${verifyResult.errors}", verifyResult.isVerified)
      assertTrue("V1 missing on $pkg", verifyResult.isVerifiedUsingV1Scheme)
      assertTrue("V2 missing on $pkg", verifyResult.isVerifiedUsingV2Scheme)
      assertTrue("V3 missing on $pkg", verifyResult.isVerifiedUsingV3Scheme)

      ZipFile(signedClone).use { zip ->
        val arsc = zip.getEntry("resources.arsc")
        assertNotNull(arsc)
        assertEquals(ZipEntry.STORED, arsc!!.method)
        assertNotNull(zip.getEntry("lib/arm64-v8a/libbing_native.so"))
        assertNotNull(zip.getEntry("res/drawable-xxhdpi-v4/icon.webp"))
        assertNull(zip.getEntry("lib/armeabi-v7a/liblegacy.so"))

        val manifestBytes = zip.getInputStream(zip.getEntry("AndroidManifest.xml")).use { it.readBytes() }
        val parsed = AxmlParserAndPatcher.parseManifestInfo(manifestBytes)
        assertEquals(pkg, parsed.packageName)
        assertEquals(label, parsed.appLabel)
        assertEquals(true, parsed.extractNativeLibs)
        assertFalse(parsed.isSplitRequired)
        assertTrue(parsed.xmlPreview.contains("$pkg.fileprovider"))
        assertTrue(parsed.xmlPreview.contains("$pkg.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"))
      }

      val offsets = inspectZipDataOffsets(signedClone)
      val arscOffset = offsets["resources.arsc"]
      assertNotNull(arscOffset)
      assertEquals("resources.arsc must stay 4-byte aligned in $pkg", 0L, arscOffset!! % 4L)
    }
  }

  private fun writeRawStored(zos: ZipOutputStream, name: String, data: ByteArray) {
    val crc = CRC32().apply { update(data) }.value
    val entry =
      ZipEntry(name).apply {
        method = ZipEntry.STORED
        size = data.size.toLong()
        compressedSize = data.size.toLong()
        this.crc = crc
      }
    zos.putNextEntry(entry)
    zos.write(data)
    zos.closeEntry()
  }

  private fun inspectZipDataOffsets(apkFile: File): Map<String, Long> {
    val bytes = apkFile.readBytes()
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val result = mutableMapOf<String, Long>()
    var pos = 0
    while (pos + 30 <= bytes.size) {
      val sig = buf.getInt(pos)
      if (sig != 0x04034b50) break
      val flags = buf.getShort(pos + 6).toInt() and 0xFFFF
      val compSize = buf.getInt(pos + 18).toLong() and 0xFFFFFFFFL
      val nameLen = buf.getShort(pos + 26).toInt() and 0xFFFF
      val extraLen = buf.getShort(pos + 28).toInt() and 0xFFFF
      val name = String(bytes, pos + 30, nameLen, Charsets.UTF_8)
      val dataStart = pos + 30 + nameLen + extraLen
      result[name] = dataStart.toLong()
      if ((flags and 0x0008) != 0) {
        var scan = dataStart
        while (scan + 4 <= bytes.size) {
          val nextSig = buf.getInt(scan)
          if (nextSig == 0x04034b50 || nextSig == 0x02014b50) break
          scan++
        }
        pos = scan
      } else {
        pos = (dataStart + compSize).toInt()
      }
    }
    return result
  }

  private fun buildBingManifest(): ByteArray {
    val strings =
      listOf(
        "label", // 0
        "name", // 1
        "authorities", // 2
        "minSdkVersion", // 3
        "versionCode", // 4
        "versionName", // 5
        "targetSdkVersion", // 6
        "extractNativeLibs", // 7
        "isSplitRequired", // 8
        "http://schemas.android.com/apk/res/android", // 9
        "manifest", // 10
        "package", // 11
        "com.microsoft.bing", // 12
        "31.9.430611026", // 13
        "uses-sdk", // 14
        "permission", // 15
        "com.microsoft.bing.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", // 16
        "application", // 17
        "Bing", // 18
        "provider", // 19
        "com.microsoft.bing.BingFileProvider", // 20
        "com.microsoft.bing.fileprovider", // 21
      )
    val resIds =
      intArrayOf(
        AxmlParserAndPatcher.ATTR_LABEL,
        AxmlParserAndPatcher.ATTR_NAME,
        AxmlParserAndPatcher.ATTR_AUTHORITIES,
        AxmlParserAndPatcher.ATTR_MIN_SDK_VERSION,
        AxmlParserAndPatcher.ATTR_VERSION_CODE,
        AxmlParserAndPatcher.ATTR_VERSION_NAME,
        AxmlParserAndPatcher.ATTR_TARGET_SDK_VERSION,
        AxmlParserAndPatcher.ATTR_EXTRACT_NATIVE_LIBS,
        AxmlParserAndPatcher.ATTR_IS_SPLIT_REQUIRED,
      )
    val chunks =
      listOf(
        encodeSp(strings),
        encodeRm(resIds),
        encodeStart(
          10,
          listOf(
            intArrayOf(-1, 11, 12, 0x03, 12),
            intArrayOf(9, 4, -1, 0x10, 430611026),
            intArrayOf(9, 5, 13, 0x03, 13),
          ),
        ),
        encodeStart(
          14,
          listOf(
            intArrayOf(9, 3, -1, 0x10, 30),
            intArrayOf(9, 6, -1, 0x10, 36),
          ),
        ),
        encodeEnd(14),
        encodeStart(15, listOf(intArrayOf(9, 1, 16, 0x03, 16))),
        encodeEnd(15),
        encodeStart(
          17,
          listOf(
            intArrayOf(9, 0, 18, 0x03, 18),
            intArrayOf(9, 7, -1, 0x12, 0),
            intArrayOf(9, 8, -1, 0x12, -1),
          ),
        ),
        encodeStart(
          19,
          listOf(
            intArrayOf(9, 1, 20, 0x03, 20),
            intArrayOf(9, 2, 21, 0x03, 21),
          ),
        ),
        encodeEnd(19),
        encodeEnd(17),
        encodeEnd(10),
      )
    val total = 8 + chunks.sumOf { it.size }
    val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
    out.putShort(0x0003)
    out.putShort(8)
    out.putInt(total)
    chunks.forEach { out.put(it) }
    return out.array()
  }

  private fun encodeSp(strings: List<String>): ByteArray {
    val offsets = IntArray(strings.size)
    val data = ByteArrayOutputStream()
    for (i in strings.indices) {
      offsets[i] = data.size()
      val s = strings[i]
      data.write(s.length)
      val b = s.toByteArray(Charsets.UTF_8)
      data.write(b.size)
      data.write(b)
      data.write(0)
    }
    while (data.size() % 4 != 0) data.write(0)
    val bytes = data.toByteArray()
    val stringsStart = 28 + strings.size * 4
    val total = stringsStart + bytes.size
    val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0001)
    buf.putShort(28)
    buf.putInt(total)
    buf.putInt(strings.size)
    buf.putInt(0)
    buf.putInt(0x100)
    buf.putInt(stringsStart)
    buf.putInt(0)
    offsets.forEach { buf.putInt(it) }
    buf.put(bytes)
    return buf.array()
  }

  private fun encodeRm(resIds: IntArray): ByteArray {
    val total = 8 + resIds.size * 4
    val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0180)
    buf.putShort(8)
    buf.putInt(total)
    resIds.forEach { buf.putInt(it) }
    return buf.array()
  }

  private fun encodeStart(nameIdx: Int, attrs: List<IntArray>): ByteArray {
    val total = 16 + 20 + attrs.size * 20
    val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0102)
    buf.putShort(16)
    buf.putInt(total)
    buf.putInt(1)
    buf.putInt(-1)
    buf.putInt(-1)
    buf.putInt(nameIdx)
    buf.putShort(20)
    buf.putShort(20)
    buf.putShort(attrs.size.toShort())
    buf.putShort(0)
    buf.putShort(0)
    buf.putShort(0)
    for (a in attrs) {
      buf.putInt(a[0])
      buf.putInt(a[1])
      buf.putInt(a[2])
      buf.putShort(8)
      buf.put(0)
      buf.put(a[3].toByte())
      buf.putInt(a[4])
    }
    return buf.array()
  }

  private fun encodeEnd(nameIdx: Int): ByteArray {
    val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0103)
    buf.putShort(16)
    buf.putInt(24)
    buf.putInt(1)
    buf.putInt(-1)
    buf.putInt(-1)
    buf.putInt(nameIdx)
    return buf.array()
  }
}
