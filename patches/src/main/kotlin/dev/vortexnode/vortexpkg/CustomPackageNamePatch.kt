package dev.vortexnode.vortexpkg

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.w3c.dom.Element

private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
private const val YT_SETTINGS_ACTIVITY = "Lcom/google/android/apps/youtube/app/settings/SettingsActivity;"

private val fixMorpheSettingsIntentPatch = bytecodePatch(
    description = "Rewrites app.morphe.* explicit intents in YouTube SettingsActivity to the active package name at runtime.",
) {
    execute {
        classDefForEach { classDef ->
            if (classDef.type != YT_SETTINGS_ACTIVITY) return@classDefForEach

            val mutableClass = mutableClassDefBy(classDef)
            val helperSmali = """
                if-eqz p1, :vortex_done
                invoke-virtual {p1}, Landroid/content/Intent;->getComponent()Landroid/content/ComponentName;
                move-result-object v0
                if-eqz v0, :vortex_done
                invoke-virtual {v0}, Landroid/content/ComponentName;->getPackageName()Ljava/lang/String;
                move-result-object v1
                if-eqz v1, :vortex_done
                const-string v2, "app.morphe.android.gms"
                invoke-virtual {v1, v2}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
                move-result v2
                if-nez v2, :vortex_done
                const-string v2, "app.morphe."
                invoke-virtual {v1, v2}, Ljava/lang/String;->startsWith(Ljava/lang/String;)Z
                move-result v1
                if-eqz v1, :vortex_done
                invoke-virtual {p0}, Landroid/content/Context;->getPackageName()Ljava/lang/String;
                move-result-object v1
                invoke-virtual {v0}, Landroid/content/ComponentName;->getClassName()Ljava/lang/String;
                move-result-object v0
                invoke-virtual {p1, v1, v0}, Landroid/content/Intent;->setClassName(Ljava/lang/String;Ljava/lang/String;)Landroid/content/Intent;
                :vortex_done
                return-void
            """.trimIndent()

            val helperMethod = ImmutableMethod(
                mutableClass.type,
                "vortexFixIntent",
                listOf(
                    ImmutableMethodParameter("Landroid/content/Context;", null, null),
                    ImmutableMethodParameter("Landroid/content/Intent;", null, null),
                ),
                "V",
                AccessFlags.PRIVATE.value or AccessFlags.STATIC.value,
                null,
                null,
                MutableMethodImplementation(5),
            ).toMutable().apply {
                addInstructions(0, helperSmali)
            }

            mutableClass.methods.add(helperMethod)

            mutableClass.methods
                .filter { it.name == "startActivity" && it.parameterTypes.firstOrNull() == "Landroid/content/Intent;" }
                .forEach { method ->
                    method.addInstructions(
                        0,
                        "invoke-static {p0, p1}, $YT_SETTINGS_ACTIVITY->vortexFixIntent(Landroid/content/Context;Landroid/content/Intent;)V",
                    )
                }
        }
    }
}

@Suppress("unused")
val customPackageNamePatch = resourcePatch(
    name = "Custom package name",
    description = "Forces any custom package name without the app.morphe prefix (ideal for Samsung Video brightness whitelist).",
    default = false,
) {
    dependsOn(fixMorpheSettingsIntentPatch)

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
