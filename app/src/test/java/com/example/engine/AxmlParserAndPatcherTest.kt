package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AxmlParserAndPatcherTest {

  @Test
  fun testUtf8AxmlParseAndPatchRoundtrip() {
    val sampleAxml = buildSyntheticAxml(useUtf8 = true)
    val initial = AxmlParserAndPatcher.parseManifestInfo(sampleAxml)
    assertEquals("com.demo.original", initial.packageName)
    assertEquals("OriginalApp", initial.appLabel)
    assertEquals(10, initial.versionCode)
    assertEquals("1.0.0", initial.versionName)
    assertEquals(26, initial.minSdkVersion)
    assertEquals(34, initial.targetSdkVersion)

    val patchedBytes =
      AxmlParserAndPatcher.patch(
        sampleAxml,
        ManifestPatchSpec(
          packageName = "com.demo.cloned",
          appLabel = "Cloned App GM",
          versionCode = 42,
          versionName = "2.5.0",
          installLocation = 2,
          minSdkVersion = 28,
          targetSdkVersion = 35,
        ),
      )

    val reparsed = AxmlParserAndPatcher.parseManifestInfo(patchedBytes)
    assertEquals("com.demo.cloned", reparsed.packageName)
    assertEquals("Cloned App GM", reparsed.appLabel)
    assertEquals(42, reparsed.versionCode)
    assertEquals("2.5.0", reparsed.versionName)
    assertEquals(2, reparsed.installLocation)
    assertEquals(28, reparsed.minSdkVersion)
    assertEquals(35, reparsed.targetSdkVersion)
    assertTrue(reparsed.xmlPreview.contains("com.demo.cloned"))
  }

  @Test
  fun testUtf16AxmlParseAndPatchRoundtrip() {
    val sampleAxml = buildSyntheticAxml(useUtf8 = false)
    val patchedBytes =
      AxmlParserAndPatcher.patch(
        sampleAxml,
        ManifestPatchSpec(
          packageName = "com.utf16.edited",
          appLabel = "Edited UTF16",
          versionCode = 99,
          versionName = "9.9",
          installLocation = 1,
          minSdkVersion = 24,
          targetSdkVersion = 34,
        ),
      )

    val reparsed = AxmlParserAndPatcher.parseManifestInfo(patchedBytes)
    assertEquals("com.utf16.edited", reparsed.packageName)
    assertEquals("Edited UTF16", reparsed.appLabel)
    assertEquals(99, reparsed.versionCode)
    assertEquals("9.9", reparsed.versionName)
    assertEquals(1, reparsed.installLocation)
    assertEquals(24, reparsed.minSdkVersion)
    assertEquals(34, reparsed.targetSdkVersion)
  }

  @Test
  fun testUniversalCloneConflictResolution() {
    val strings =
      listOf(
        "label", // 0
        "name", // 1
        "manageSpaceActivity", // 2
        "permission", // 3
        "readPermission", // 4
        "writePermission", // 5
        "permissionGroup", // 6
        "sharedUserId", // 7
        "authorities", // 8
        "targetActivity", // 9
        "sharedUserLabel", // 10
        "backupAgent", // 11
        "value", // 12
        "http://schemas.android.com/apk/res/android", // 13
        "manifest", // 14
        "package", // 15
        "com.demo.original", // 16
        "com.demo.shared", // 17
        "permission-group", // 18
        "org.sdk.GROUP_CUSTOM", // 19
        "permission-tree", // 20
        "com.demo.original.tree", // 21
        "permission", // 22 (tag name)
        "com.demo.original.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", // 23
        "org.thirdparty.permission.C2D_MESSAGE", // 24
        "uses-permission", // 25
        "uses-permission-sdk-23", // 26
        "android.permission.INTERNET", // 27
        "com.google.android.c2dm.permission.RECEIVE", // 28
        "com.google.android.gms.permission.AD_ID", // 29
        "com.android.vending.BILLING", // 30
        "application", // 31
        ".MyBackup", // 32
        "ManageSpace", // 33
        "activity", // 34
        ".MainActivity", // 35
        "activity-alias", // 36
        ".AliasTarget", // 37
        "service", // 38
        "BareService", // 39
        "provider", // 40
        "com.demo.original.MyProvider", // 41
        "com.demo.original;com.demo.original.fileprovider;com.facebook.provider.App;com.demo.originalextra.init", // 42
        "meta-data", // 43
        "shared_meta", // 44
        "com.demo.original.fileprovider", // 45
        "com.demo.original.ReadPerm", // 46
        "com.demo.original.WritePerm", // 47
      )
    val resIds =
      intArrayOf(
        AxmlParserAndPatcher.ATTR_LABEL,
        AxmlParserAndPatcher.ATTR_NAME,
        AxmlParserAndPatcher.ATTR_MANAGE_SPACE_ACTIVITY,
        AxmlParserAndPatcher.ATTR_PERMISSION,
        AxmlParserAndPatcher.ATTR_READ_PERMISSION,
        AxmlParserAndPatcher.ATTR_WRITE_PERMISSION,
        AxmlParserAndPatcher.ATTR_PERMISSION_GROUP,
        AxmlParserAndPatcher.ATTR_SHARED_USER_ID,
        AxmlParserAndPatcher.ATTR_AUTHORITIES,
        AxmlParserAndPatcher.ATTR_TARGET_ACTIVITY,
        AxmlParserAndPatcher.ATTR_SHARED_USER_LABEL,
        AxmlParserAndPatcher.ATTR_BACKUP_AGENT,
        AxmlParserAndPatcher.ATTR_VALUE,
      )

    val chunks =
      listOf(
        encodeTestStringPool(strings, useUtf8 = true),
        encodeTestResourceMap(resIds),
        encodeTestStartElement(
          14,
          listOf(
            intArrayOf(-1, 15, 16, 0x03, 16), // package
            intArrayOf(13, 7, 17, 0x03, 17), // sharedUserId
            intArrayOf(13, 10, -1, 0x01, 0x7f0f0001), // sharedUserLabel
          ),
        ),
        encodeTestStartElement(18, listOf(intArrayOf(13, 1, 19, 0x03, 19))), // permission-group
        encodeTestEndElement(18),
        encodeTestStartElement(20, listOf(intArrayOf(13, 1, 21, 0x03, 21))), // permission-tree
        encodeTestEndElement(20),
        encodeTestStartElement(
          22,
          listOf(
            intArrayOf(13, 1, 23, 0x03, 23),
            intArrayOf(13, 6, 19, 0x03, 19),
          ),
        ), // permission (oldPkg)
        encodeTestEndElement(22),
        encodeTestStartElement(22, listOf(intArrayOf(13, 1, 24, 0x03, 24))), // permission (3rd party)
        encodeTestEndElement(22),
        encodeTestStartElement(22, listOf(intArrayOf(13, 1, 46, 0x03, 46))), // ReadPerm
        encodeTestEndElement(22),
        encodeTestStartElement(22, listOf(intArrayOf(13, 1, 47, 0x03, 47))), // WritePerm
        encodeTestEndElement(22),
        // uses-permission (custom + system)
        encodeTestStartElement(25, listOf(intArrayOf(13, 1, 24, 0x03, 24))),
        encodeTestEndElement(25),
        encodeTestStartElement(26, listOf(intArrayOf(13, 1, 23, 0x03, 23))),
        encodeTestEndElement(26),
        encodeTestStartElement(25, listOf(intArrayOf(13, 1, 27, 0x03, 27))),
        encodeTestEndElement(25),
        encodeTestStartElement(25, listOf(intArrayOf(13, 1, 28, 0x03, 28))),
        encodeTestEndElement(25),
        encodeTestStartElement(25, listOf(intArrayOf(13, 1, 29, 0x03, 29))),
        encodeTestEndElement(25),
        encodeTestStartElement(25, listOf(intArrayOf(13, 1, 30, 0x03, 30))),
        encodeTestEndElement(25),
        // application
        encodeTestStartElement(
          31,
          listOf(
            intArrayOf(13, 11, 32, 0x03, 32), // backupAgent=".MyBackup"
            intArrayOf(13, 2, 33, 0x03, 33), // manageSpaceActivity="ManageSpace"
          ),
        ),
        encodeTestStartElement(
          34,
          listOf(
            intArrayOf(13, 1, 35, 0x03, 35), // .MainActivity
            intArrayOf(13, 3, 24, 0x03, 24), // android:permission="org.thirdparty.permission.C2D_MESSAGE"
          ),
        ),
        encodeTestEndElement(34),
        encodeTestStartElement(
          36,
          listOf(
            intArrayOf(13, 1, 35, 0x03, 35),
            intArrayOf(13, 9, 37, 0x03, 37), // targetActivity=".AliasTarget"
          ),
        ),
        encodeTestEndElement(36),
        encodeTestStartElement(
          38,
          listOf(
            intArrayOf(13, 1, 39, 0x03, 39), // BareService
            intArrayOf(13, 3, 28, 0x03, 28), // system permission MUST stay untouched
          ),
        ),
        encodeTestEndElement(38),
        encodeTestStartElement(
          40,
          listOf(
            intArrayOf(13, 1, 41, 0x03, 41), // com.demo.original.MyProvider
            intArrayOf(13, 8, 42, 0x03, 42), // mixed semicolon authorities
            intArrayOf(13, 4, 46, 0x03, 46), // readPermission
            intArrayOf(13, 5, 47, 0x03, 47), // writePermission
          ),
        ),
        encodeTestEndElement(40),
        // meta-data sharing exact string index 42 with provider authorities (must stay untouched!)
        encodeTestStartElement(
          43,
          listOf(
            intArrayOf(13, 1, 44, 0x03, 44),
            intArrayOf(13, 12, 42, 0x03, 42),
          ),
        ),
        encodeTestEndElement(43),
        encodeTestEndElement(31),
        encodeTestEndElement(14),
      )

    val total = 8 + chunks.sumOf { it.size }
    val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
    out.putShort(0x0003)
    out.putShort(8)
    out.putInt(total)
    chunks.forEach { out.put(it) }
    val sourceAxml = out.array()

    // 1. Editing without changing package name must preserve sharedUserId
    val samePkgPatched =
      AxmlParserAndPatcher.patch(
        sourceAxml,
        ManifestPatchSpec(packageName = "com.demo.original", appLabel = "SamePkg"),
      )
    val samePkgXml = AxmlParserAndPatcher.parseManifestInfo(samePkgPatched).xmlPreview
    assertTrue("sharedUserId should remain when not cloning", samePkgXml.contains("sharedUserId"))

    // 2. Cloning to com.demo.clone21 resolves ALL conflicts cleanly
    val patched =
      AxmlParserAndPatcher.patch(
        sourceAxml,
        ManifestPatchSpec(packageName = "com.demo.clone21", appLabel = "Clone 21"),
      )
    val info = AxmlParserAndPatcher.parseManifestInfo(patched)
    val xml = info.xmlPreview

    assertEquals("com.demo.clone21", info.packageName)
    assertTrue("sharedUserId must be stripped", !xml.contains("sharedUserId"))
    assertTrue("sharedUserLabel must be stripped", !xml.contains("sharedUserLabel"))

    // Universal semicolon-separated provider authorities
    assertTrue(
      "Expected rewritten mixed authorities list, got:\n$xml",
      xml.contains(
        "android:authorities=\"com.demo.clone21;com.demo.clone21.fileprovider;com.facebook.provider.App.clone21;com.demo.originalextra.init.clone21\""
      ),
    )
    // Unrelated meta-data sharing original string pool entry must NOT be mutated
    assertTrue(
      "Unrelated meta-data value must remain unchanged",
      xml.contains(
        "android:value=\"com.demo.original;com.demo.original.fileprovider;com.facebook.provider.App;com.demo.originalextra.init\""
      ),
    )

    // Custom permissions, permission-group, permission-tree, and component references
    assertTrue(xml.contains("org.sdk.GROUP_CUSTOM.clone21"))
    assertTrue(xml.contains("com.demo.clone21.tree"))
    assertTrue(xml.contains("com.demo.clone21.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"))
    assertTrue(xml.contains("org.thirdparty.permission.C2D_MESSAGE.clone21"))
    assertTrue(xml.contains("android:permissionGroup=\"org.sdk.GROUP_CUSTOM.clone21\""))
    assertTrue(xml.contains("android:permission=\"org.thirdparty.permission.C2D_MESSAGE.clone21\""))
    assertTrue(xml.contains("android:readPermission=\"com.demo.clone21.ReadPerm\""))
    assertTrue(xml.contains("android:writePermission=\"com.demo.clone21.WritePerm\""))

    // System permissions MUST NOT be renamed
    assertTrue(xml.contains("android:name=\"android.permission.INTERNET\""))
    assertTrue(xml.contains("android:name=\"com.google.android.c2dm.permission.RECEIVE\""))
    assertTrue(xml.contains("android:name=\"com.google.android.gms.permission.AD_ID\""))
    assertTrue(xml.contains("android:name=\"com.android.vending.BILLING\""))
    assertTrue(xml.contains("android:permission=\"com.google.android.c2dm.permission.RECEIVE\""))

    // Relative class expansion & preserving original DEX class package names
    assertTrue(xml.contains("android:backupAgent=\"com.demo.original.MyBackup\""))
    assertTrue(xml.contains("android:manageSpaceActivity=\"com.demo.original.ManageSpace\""))
    assertTrue(xml.contains("android:name=\"com.demo.original.MainActivity\""))
    assertTrue(xml.contains("android:targetActivity=\"com.demo.original.AliasTarget\""))
    assertTrue(xml.contains("android:name=\"com.demo.original.BareService\""))
    assertTrue(xml.contains("android:name=\"com.demo.original.MyProvider\""))
  }

  private fun buildSyntheticAxml(useUtf8: Boolean): ByteArray {
    // String pool entries:
    // 0: label, 1: minSdkVersion, 2: versionCode, 3: versionName, 4: targetSdkVersion
    // 5: http://schemas.android.com/apk/res/android
    // 6: manifest, 7: package, 8: com.demo.original, 9: 1.0.0
    // 10: uses-sdk, 11: application, 12: OriginalApp
    val strings =
      listOf(
        "label",
        "minSdkVersion",
        "versionCode",
        "versionName",
        "targetSdkVersion",
        "http://schemas.android.com/apk/res/android",
        "manifest",
        "package",
        "com.demo.original",
        "1.0.0",
        "uses-sdk",
        "application",
        "OriginalApp",
      )
    val resIds =
      intArrayOf(
        AxmlParserAndPatcher.ATTR_LABEL,
        AxmlParserAndPatcher.ATTR_MIN_SDK_VERSION,
        AxmlParserAndPatcher.ATTR_VERSION_CODE,
        AxmlParserAndPatcher.ATTR_VERSION_NAME,
        AxmlParserAndPatcher.ATTR_TARGET_SDK_VERSION,
      )

    val spChunk = encodeTestStringPool(strings, useUtf8)
    val rmChunk = encodeTestResourceMap(resIds)

    val manifestStart =
      encodeTestStartElement(
        nameIdx = 6,
        attrs =
          listOf(
            intArrayOf(-1, 7, 8, 0x03, 8), // package="com.demo.original"
            intArrayOf(5, 2, -1, 0x10, 10), // android:versionCode=10
            intArrayOf(5, 3, 9, 0x03, 9), // android:versionName="1.0.0"
          ),
      )
    val usesSdkStart =
      encodeTestStartElement(
        nameIdx = 10,
        attrs =
          listOf(
            intArrayOf(5, 1, -1, 0x10, 26), // android:minSdkVersion=26
            intArrayOf(5, 4, -1, 0x10, 34), // android:targetSdkVersion=34
          ),
      )
    val usesSdkEnd = encodeTestEndElement(10)
    val appStart =
      encodeTestStartElement(
        nameIdx = 11,
        attrs =
          listOf(
            intArrayOf(5, 0, 12, 0x03, 12), // android:label="OriginalApp"
          ),
      )
    val appEnd = encodeTestEndElement(11)
    val manifestEnd = encodeTestEndElement(6)

    val body =
      listOf(spChunk, rmChunk, manifestStart, usesSdkStart, usesSdkEnd, appStart, appEnd, manifestEnd)
    val totalSize = 8 + body.sumOf { it.size }
    val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
    out.putShort(0x0003)
    out.putShort(8)
    out.putInt(totalSize)
    body.forEach { out.put(it) }
    return out.array()
  }

  private fun encodeTestStringPool(strings: List<String>, useUtf8: Boolean): ByteArray {
    val offsets = IntArray(strings.size)
    val data = ByteArrayOutputStream()
    for (i in strings.indices) {
      offsets[i] = data.size()
      val s = strings[i]
      if (useUtf8) {
        data.write(s.length)
        val b = s.toByteArray(Charsets.UTF_8)
        data.write(b.size)
        data.write(b)
        data.write(0)
      } else {
        data.write(s.length and 0xFF)
        data.write((s.length shr 8) and 0xFF)
        data.write(s.toByteArray(Charsets.UTF_16LE))
        data.write(0)
        data.write(0)
      }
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
    buf.putInt(if (useUtf8) 0x100 else 0)
    buf.putInt(stringsStart)
    buf.putInt(0)
    offsets.forEach { buf.putInt(it) }
    buf.put(bytes)
    return buf.array()
  }

  private fun encodeTestResourceMap(resIds: IntArray): ByteArray {
    val total = 8 + resIds.size * 4
    val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0180)
    buf.putShort(8)
    buf.putInt(total)
    resIds.forEach { buf.putInt(it) }
    return buf.array()
  }

  private fun encodeTestStartElement(nameIdx: Int, attrs: List<IntArray>): ByteArray {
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
      buf.putInt(a[0]) // ns
      buf.putInt(a[1]) // name
      buf.putInt(a[2]) // rawValue
      buf.putShort(8)
      buf.put(0)
      buf.put(a[3].toByte()) // type
      buf.putInt(a[4]) // data
    }
    return buf.array()
  }

  private fun encodeTestEndElement(nameIdx: Int): ByteArray {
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
