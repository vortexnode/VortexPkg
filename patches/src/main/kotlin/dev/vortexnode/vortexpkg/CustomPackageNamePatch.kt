package dev.vortexnode.vortexpkg

import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.w3c.dom.Element

private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

@Suppress("unused")
val customPackageNamePatch = resourcePatch(
    name = "Custom package name",
    description = "Forces any custom package name without the app.morphe prefix (ideal for Samsung Video brightness whitelist).",
    default = false,
) {
    val packageNameOption by stringOption(
        key = "packageName",
        default = "com.google.android.apps.youtube.kids",
        values = mapOf(
            "YouTube Kids" to "com.google.android.apps.youtube.kids",
            "Crunchyroll" to "com.crunchyroll.crunchyroid",
            "Netflix" to "com.netflix.mediaclient",
            "Prime Video" to "com.amazon.avod.thirdpartyclient",
            "MX Player" to "com.mxtech.videoplayer.ad",
            "MX Player Pro" to "com.mxtech.videoplayer.pro",
            "IMDb" to "com.imdb.mobile",
            "TikTok" to "com.zhiliaoapp.musically",
            "Hulu" to "com.hulu.plus",
            "Twitch" to "tv.twitch.android.app",
            "Vimeo" to "com.vimeo.android.videoapp",
            "VLC" to "org.videolan.vlc",
            "Google TV" to "com.google.android.videos",
        ),
        title = "Package name",
        description = "Target package name (pick a preset or type any custom package name).",
        required = true,
    )

    finalize {
        val targetPackage = packageNameOption?.trim().orEmpty()
        require(PACKAGE_NAME_REGEX.matches(targetPackage)) {
            "Invalid package name: '$targetPackage'"
        }

        var currentPackage = ""

        document("AndroidManifest.xml").use { doc ->
            val manifest = doc.documentElement
            currentPackage = manifest.getAttribute("package").trim()
            if (currentPackage.isEmpty() || currentPackage == targetPackage) return@use

            val componentTags = listOf("activity", "activity-alias", "service", "receiver", "provider")
            for (tag in componentTags) {
                val nodes = doc.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as? Element ?: continue
                    val name = el.getAttribute("android:name")
                    if (name.startsWith(".")) {
                        el.setAttribute("android:name", "$currentPackage$name")
                    }
                    if (tag == "activity-alias") {
                        val target = el.getAttribute("android:targetActivity")
                        if (target.startsWith(".")) {
                            el.setAttribute("android:targetActivity", "$currentPackage$target")
                        }
                    }
                }
            }

            manifest.setAttribute("package", targetPackage)

            val providers = doc.getElementsByTagName("provider")
            for (i in 0 until providers.length) {
                val el = providers.item(i) as? Element ?: continue
                val auth = el.getAttribute("android:authorities")
                if (auth.isNotEmpty() && auth.contains(currentPackage)) {
                    el.setAttribute("android:authorities", auth.replace(currentPackage, targetPackage))
                }
            }

            for (tag in listOf("permission", "uses-permission")) {
                val nodes = doc.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as? Element ?: continue
                    val perm = el.getAttribute("android:name")
                    if (perm.startsWith("$currentPackage.")) {
                        el.setAttribute("android:name", perm.replaceFirst(currentPackage, targetPackage))
                    }
                }
            }
        }

        if (currentPackage.isEmpty() || currentPackage == targetPackage) return@finalize

        val resDir = get("res")
        if (resDir.exists() && resDir.isDirectory) {
            val xmlDirs = resDir.listFiles { f -> f.isDirectory && f.name.startsWith("xml") } ?: emptyArray()
            for (dir in xmlDirs) {
                val xmlFiles = dir.listFiles { f -> f.isFile && f.extension == "xml" } ?: continue
                for (file in xmlFiles) {
                    if (!file.readText().contains(currentPackage)) continue
                    document("res/${dir.name}/${file.name}").use { doc ->
                        val allNodes = doc.getElementsByTagName("*")
                        for (i in 0 until allNodes.length) {
                            val el = allNodes.item(i) as? Element ?: continue
                            if (el.getAttribute("android:targetPackage") == currentPackage) {
                                el.setAttribute("android:targetPackage", targetPackage)
                            }
                        }
                    }
                }
            }
        }
    }
}
