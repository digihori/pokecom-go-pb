package pb.evaluation.ui

import androidx.compose.runtime.*
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.*
import pb.evaluation.ProbeCommand
import pb.evaluation.SessionProbe
import pb.evaluation.BasicProbeProgram
import pb.evaluation.BasicProbeSamples
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification

fun MainViewController() = ComposeUIViewController {
    val scope = rememberCoroutineScope()
    val session = remember { SessionProbe(CoroutineScope(scope.coroutineContext + Dispatchers.Default), program = BasicProbeProgram.parse(BasicProbeSamples.source)) }
    DisposableEffect(session) {
        val center = NSNotificationCenter.defaultCenter
        val background = center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) {
            scope.launch { session.submit(ProbeCommand.Foreground(false)) }
        }
        val foreground = center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) {
            scope.launch { session.submit(ProbeCommand.Foreground(true)) }
        }
        onDispose { center.removeObserver(background); center.removeObserver(foreground) }
    }
    ProbeScreen(session)
}

fun probeSmokeReport(): String = pb.evaluation.runProbeSmoke()
