package app.windowshopper.patches.amazon

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val SHOPPING = "Lapp/windowshopper/extension/amazon/Shopping;"
private const val SEARCH = "Lapp/windowshopper/extension/amazon/Search;"
private const val SETTINGS = "Lapp/windowshopper/extension/amazon/Settings;"
private val AMAZON = Compatibility(
    packageName = "in.amazon.mShop.android.shopping",
    name = "Amazon India",
    appIconColor = 0xFF9900,
    targets = listOf(AppTarget(version = "32.20.2.300")),
)

private val amazonExtension = bytecodePatch {
    compatibleWith(AMAZON)
    extendWith("extensions/amazon.mpe")
    execute {
        mutableClassDefBy("Lcom/amazon/mShop/MShopApplication;").methods.single {
            it.name == "onCreate" && it.parameterTypes.isEmpty() && it.returnType == "V"
        }.addInstructions(0, "invoke-static/range {p0 .. p0}, $SETTINGS->initialize(Landroid/content/Context;)V")
        val menu = mutableClassDefBy("Lcom/amazon/mobile/ssnap/SsnapFragmentImpl;").methods.single {
            it.name == "onViewCreated" && it.parameterTypes.map(CharSequence::toString) ==
                listOf("Landroid/view/View;", "Landroid/os/Bundle;") && it.returnType == "V"
        }
        menu.addInstructions(0,
            "invoke-static/range {p0 .. p1}, Lapp/windowshopper/extension/amazon/SettingsUi;->addMenuEntry(Ljava/lang/Object;Landroid/view/View;)V")
    }
}

private fun BytecodePatchContext.enableMarker(owner: String, name: String) {
    mutableClassDefBy(owner).methods.single {
        it.name == name && it.returnType == "Z" && it.parameterTypes.isEmpty()
    }.replaceInstruction(0, "const/4 v0, 0x1")
}

private val amazonContent = bytecodePatch {
    compatibleWith(AMAZON)
    dependsOn(amazonExtension)
    execute {
        for ((owner, initializer) in listOf(
            "Lcom/amazon/mShop/web/MShopWebView;" to "initialize",
            "Lcom/amazon/mShop/webview/ConfigurableWebView;" to "initializeGlobalWebSettings",
        )) {
            val initialize = mutableClassDefBy(owner).methods.single {
                it.name == initializer && it.parameterTypes.isEmpty() && it.returnType == "V"
            }
            initialize.addInstructions(0,
                "invoke-static/range {p0 .. p0}, $SEARCH->install(Landroid/webkit/WebView;)V")
        }
        for (owner in listOf(
            "Lcom/amazon/mShop/web/MShopWebViewClient;",
            "Lcom/amazon/mShop/webview/ConfigurableWebViewClient;",
        )) {
            val finish = mutableClassDefBy(owner).methods.single {
                it.name == "onPageFinished" && it.returnType == "V" &&
                    it.parameterTypes.map(CharSequence::toString) == listOf(
                        "Landroid/webkit/WebView;", "Ljava/lang/String;")
            }
            finish.addInstructions(0,
                "invoke-static/range {p1 .. p2}, $SEARCH->onPageFinished(Landroid/webkit/WebView;Ljava/lang/String;)V")
        }
    }
}

val hideAdsAndSponsored = bytecodePatch(
    name = "Hide ads and sponsored products",
    description = "Hides identified Amazon shopping web ads and sponsored product cards locally without changing requests.",
) {
    compatibleWith(AMAZON)
    dependsOn(amazonContent)
    execute {
        enableMarker(SEARCH, "hideAdsEnabled")
    }
}

val sortByRatingCount = bytecodePatch(
    name = "Sort loaded Amazon results by rating count",
    description = "Sorts loaded Amazon search products by rating count, and Amazon Now results by price or displayed quantity. Does not fetch unloaded results.",
) {
    compatibleWith(AMAZON)
    dependsOn(amazonContent)
    execute {
        enableMarker(SEARCH, "sortEnabled")
    }
}

val hideSubcategoryTray = bytecodePatch(
    name = "Hide search subcategory tray",
    description = "Hides the pictured subcategory shortcuts below search filters. Filters and organic results stay unchanged.",
) {
    compatibleWith(AMAZON)
    dependsOn(amazonContent)
    execute { enableMarker(SEARCH, "hideSubcategoriesEnabled") }
}

val hideNowSearchTray = bytecodePatch(
    name = "Hide Amazon Now search tray",
    description = "Hides the Amazon Now recommendation tray in regular search results.",
) {
    compatibleWith(AMAZON)
    dependsOn(amazonContent)
    execute { enableMarker(SEARCH, "hideNowTrayEnabled") }
}

val hideCartRecommendationTrays = bytecodePatch(
    name = "Hide cart recommendation trays",
    description = "Hides identified cart recommendation and sponsored trays and their empty card shells without modifying cart items or checkout.",
) {
    compatibleWith(AMAZON)
    dependsOn(amazonContent)
    execute { enableMarker("Lapp/windowshopper/extension/amazon/Cart;", "enabled") }
}

val quietRufusCues = bytecodePatch(
    name = "Quiet Rufus proactive cues",
    description = "Stops unsolicited Rufus cue animations without disabling manual Rufus entry, eligibility or request handling.",
) {
    compatibleWith(AMAZON)
    dependsOn(amazonExtension)
    execute {
        enableMarker(SETTINGS, "quietRufusAvailable")
        val manager = mutableClassDefBy("Lcom/amazon/mShop/savX/manager/proactivecue/SavXProactiveCueManager;")
        val show = manager.methods.single {
            it.name == "onProactiveSignal\$lambda\$0" && it.returnType == "V" &&
                it.parameterTypes.map(CharSequence::toString) == listOf(
                    "Lcom/amazon/mShop/savX/service/SavXTabBarService;", manager.type)
        }
        check(show.implementation!!.registerCount > 2) { "Rufus cue hook needs a local register" }
        show.addInstructionsWithLabels(0, """
            invoke-static {}, $SETTINGS->quietRufus()Z
            move-result v0
            if-eqz v0, :original
            return-void
        """.trimIndent(), ExternalLabel("original", show.implementation!!.instructions.first()))
    }
}

val hideScreenshotSharing = bytecodePatch(
    name = "Hide automatic screenshot sharing",
    description = "Stops product screenshots from automatically opening Amazon's share sheet. Screenshots and manual sharing remain available.",
) {
    compatibleWith(AMAZON)
    dependsOn(amazonExtension)
    execute {
        enableMarker(SETTINGS, "screenshotSharingAvailable")
        val screenshot = mutableClassDefBy("Lcom/amazon/mShop/bottomsheetframework/screenshot/ScreenshotHelper;")
            .methods.single { it.name == "onScreenshot" && it.parameterTypes.isEmpty() && it.returnType == "V" }
        check(screenshot.implementation!!.registerCount > 1) { "Screenshot hook needs a local register" }
        screenshot.addInstructionsWithLabels(0, """
            invoke-static {}, $SETTINGS->hideScreenshotSharing()Z
            move-result v0
            if-eqz v0, :original
            return-void
        """.trimIndent(), ExternalLabel("original", screenshot.implementation!!.instructions.first()))
    }
}

val shoppingTapToPlay = bytecodePatch(
    name = "Tap-to-play shopping web videos",
    description = "Requires a playback gesture on India search/product web pages and restores the original policy elsewhere. Muted autoplay and native players are not covered.",
) {
    compatibleWith(AMAZON)
    dependsOn(amazonExtension)
    execute {
        enableMarker(SETTINGS, "tapToPlayAvailable")
        for (owner in listOf(
            "Lcom/amazon/mShop/web/MShopWebViewClient;",
            "Lcom/amazon/mShop/webview/ConfigurableWebViewClient;",
        )) {
            val start = mutableClassDefBy(owner).methods.single {
                it.name == "onPageStarted" && it.returnType == "V" &&
                    it.parameterTypes.map(CharSequence::toString) == listOf(
                        "Landroid/webkit/WebView;", "Ljava/lang/String;", "Landroid/graphics/Bitmap;")
            }
            start.addInstructions(0,
                "invoke-static/range {p1 .. p2}, $SHOPPING->onPageStarted(Landroid/webkit/WebView;Ljava/lang/String;)V")
        }
    }
}
