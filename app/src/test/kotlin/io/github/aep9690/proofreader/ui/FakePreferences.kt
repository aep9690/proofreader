package io.github.aep9690.proofreader.ui

import android.content.SharedPreferences
import java.lang.reflect.Proxy

/** Strings in memory, for what [TodoState] uses; anything else fails. */
internal class FakePreferences {
    val saved = mutableMapOf<String, String?>()

    val preferences: SharedPreferences =
        fake { method, _ ->
            when (method) {
                "getAll" -> saved.toMap()
                "edit" -> editor()
                else -> error(method)
            }
        }

    private fun editor(): SharedPreferences.Editor {
        val changes = mutableMapOf<String, String?>()
        lateinit var editor: SharedPreferences.Editor
        editor =
            fake { method, args ->
                when (method) {
                    "putString" -> editor.also { changes[args[0] as String] = args[1] as String? }
                    "apply" -> saved += changes
                    else -> error(method)
                }
            }
        return editor
    }

    private inline fun <reified T> fake(crossinline answer: (method: String, args: List<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            answer(method.name, args.orEmpty().toList())
        } as T
}
