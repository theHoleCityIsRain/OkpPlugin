package io.legado.app.help.source

import io.legado.app.data.entities.BaseSource
import org.mozilla.javascript.Scriptable
import java.lang.ref.WeakReference
import kotlin.coroutines.CoroutineContext

/** 桩：阅读给每个书源复用的 JS scope */
private val scopeRef = WeakReference<Scriptable>(null)

fun BaseSource.getShareScope(context: CoroutineContext?): Scriptable? = scopeRef.get()

fun BaseSource.putShareScope(scope: Scriptable?) {
    // 只做占位，作用域复用不是必需品
}
