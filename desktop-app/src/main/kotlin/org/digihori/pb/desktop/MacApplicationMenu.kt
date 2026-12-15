package org.digihori.pb.desktop

import com.sun.jna.Callback
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer

internal fun interface MacMenuCallback : Callback {
    fun invoke(context: Pointer?)
}

/** Removes unused items from the application menu supplied by AWT on macOS. */
internal object MacApplicationMenu {
    private val log = System.getLogger(MacApplicationMenu::class.java.name)
    private val objc by lazy { NativeLibrary.getInstance("objc") }
    private val send by lazy { objc.getFunction("objc_msgSend") }
    private val registerSelector by lazy { objc.getFunction("sel_registerName") }

    // Keep the callback reachable until libdispatch runs it on AppKit's main thread.
    private val trimCallback = MacMenuCallback {
        try {
            trimNativeMenu()
        } catch (failure: Exception) {
            log.log(System.Logger.Level.WARNING, "Could not trim the macOS application menu", failure)
        } catch (failure: LinkageError) {
            log.log(System.Logger.Level.WARNING, "Could not access the macOS application menu", failure)
        }
    }

    fun trim() {
        try {
            val system = NativeLibrary.getInstance("System")
            val mainQueue = system.getGlobalVariableAddress("_dispatch_main_q")
            system.getFunction("dispatch_async_f").invokeVoid(arrayOf(mainQueue, null, trimCallback))
        } catch (failure: Exception) {
            log.log(System.Logger.Level.WARNING, "Could not schedule the macOS application menu update", failure)
        } catch (failure: LinkageError) {
            log.log(System.Logger.Level.WARNING, "Could not load the macOS menu bridge", failure)
        }
    }

    private fun selector(name: String): Pointer = registerSelector.invokePointer(arrayOf(name))

    private fun pointer(receiver: Pointer, name: String, vararg args: Any): Pointer? =
        send.invokePointer(arrayOf(receiver, selector(name), *args))

    private fun trimNativeMenu() {
        val appClass = objc.getFunction("objc_getClass").invokePointer(arrayOf("NSApplication")) ?: return
        val app = pointer(appClass, "sharedApplication") ?: return
        val menuBar = pointer(app, "mainMenu") ?: return
        val appItem = pointer(menuBar, "itemAtIndex:", 0L) ?: return
        val appMenu = pointer(appItem, "submenu") ?: return
        val servicesMenu = pointer(app, "servicesMenu")
        val hiddenActions = setOf(selector("hide:"), selector("hideOtherApplications:"), selector("unhideAllApplications:"))
        val count = send.invokeLong(arrayOf(appMenu, selector("numberOfItems")))
        val items = (0 until count).mapNotNull { pointer(appMenu, "itemAtIndex:", it) }
        var previousWasSeparator = true
        for (item in items) {
            val separator = send.invokeInt(arrayOf(item, selector("isSeparatorItem"))) and 0xff != 0
            val services = servicesMenu != null && pointer(item, "submenu") == servicesMenu
            if (services || pointer(item, "action") in hiddenActions || (separator && previousWasSeparator)) {
                send.invokeVoid(arrayOf(appMenu, selector("removeItem:"), item))
            } else {
                previousWasSeparator = separator
            }
        }
    }
}
