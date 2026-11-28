package com.aprax.teledrive.data.telegram

import org.drinkless.tdlib.TdApi

/**
 * Small reflection bridge over the generated `org.drinkless.tdlib.TdApi` types.
 *
 * Why reflection: TDLib regenerates `TdApi` from the Telegram schema on every
 * release, so constructor arity changes between versions. Every generated class,
 * however, keeps a public no-arg constructor and public fields with stable names.
 * Building requests as "empty object + named fields" therefore compiles cleanly
 * against any recent `io.github.tdlib-android:core` and survives schema bumps.
 *
 * Only the class names and field names are schema-dependent, and each usage
 * below documents the field it touches.
 */
internal object Td {

    const val PKG = "org.drinkless.tdlib.TdApi"

    /** Creates a new instance of `TdApi.<name>` using its public no-arg constructor. */
    fun new(name: String): Any {
        val cls = Class.forName("$PKG\$$name")
        return cls.getDeclaredConstructor().newInstance()
    }

    /** Sets a public field by name on a TdApi object. */
    fun set(target: Any, field: String, value: Any?) {
        val f = target.javaClass.getField(field)
        f.set(target, value)
    }

    /** Reads a public field by name from a TdApi object, or null when absent. */
    fun get(target: Any, field: String): Any? = runCatching {
        target.javaClass.getField(field).get(target)
    }.getOrNull()

    fun getLong(target: Any, field: String): Long = (get(target, field) as? Number)?.toLong() ?: 0L
    fun getInt(target: Any, field: String): Int = (get(target, field) as? Number)?.toInt() ?: 0
    fun getBool(target: Any, field: String): Boolean = (get(target, field) as? Boolean) ?: false
    fun getString(target: Any, field: String): String? = get(target, field) as? String

    /**
     * Builds a TdApi function (a `Function` subclass) by class name with the
     * given fields. Returns it typed as `TdApi.Function<*>` so it can be handed
     * to the low-level client.
     */
    fun fn(name: String, vararg fields: Pair<String, Any?>): TdApi.Function<*> {
        val obj = new(name)
        for (f in fields) set(obj, f.first, f.second)
        return obj as TdApi.Function<*>
    }

    /** Convenience: builds a plain TdApi object (not a Function) with fields. */
    fun obj(name: String, vararg fields: Pair<String, Any?>): Any {
        val obj = new(name)
        for (f in fields) set(obj, f.first, f.second)
        return obj
    }

    fun isFunction(value: Any?): Boolean = value is TdApi.Function<*>
}
