package com.aprax.teledrive.data.telegram

import android.util.Log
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
 * Field assignment is intentionally tolerant: a field that does not exist in the
 * bundled schema is skipped (and logged) instead of failing the whole request.
 * This matters because optional fields such as `sendMessage.topicId` were added
 * and renamed across TDLib releases.
 */
internal object Td {

    private const val TAG = "Td"
    const val PKG = "org.drinkless.tdlib.TdApi"

    /** Creates a new instance of `TdApi.<name>` using its public no-arg constructor. */
    fun new(name: String): Any {
        val cls = Class.forName("$PKG\$$name")
        return cls.getDeclaredConstructor().newInstance()
    }

    /** Creates a new instance of `TdApi.<name>`, or null when the class is absent. */
    fun newOrNull(name: String): Any? = runCatching { new(name) }.getOrNull()

    /** Sets a public field by name on a TdApi object. */
    fun set(target: Any, field: String, value: Any?) {
        val f = target.javaClass.getField(field)
        f.set(target, value)
    }

    /**
     * Sets a public field when it exists in the bundled schema.
     *
     * @return true when the field was written, false when it is unknown.
     */
    fun setIfPresent(target: Any, field: String, value: Any?): Boolean = runCatching {
        target.javaClass.getField(field).set(target, value)
    }.onFailure {
        Log.d(TAG, "Field '$field' not present on ${target.javaClass.simpleName} (schema mismatch)")
    }.isSuccess

    /** Reads a public field by name from a TdApi object, or null when absent. */
    fun get(target: Any, field: String): Any? = runCatching {
        target.javaClass.getField(field).get(target)
    }.getOrNull()

    fun getLong(target: Any, field: String): Long = (get(target, field) as? Number)?.toLong() ?: 0L
    fun getInt(target: Any, field: String): Int = (get(target, field) as? Number)?.toInt() ?: 0
    fun getBool(target: Any, field: String): Boolean = (get(target, field) as? Boolean) ?: false
    fun getString(target: Any, field: String): String? = get(target, field) as? String

    /** Reads a nested TdApi object field, e.g. `message.content`. */
    fun getObject(target: Any, field: String): Any? = get(target, field)

    /**
     * Null-safe variants, for chains whose intermediate value may be absent.
     *
     * `get`/`getObject` take a non-null target because most call sites already know
     * the object exists; these let a nullable chain such as
     * `content.video.thumbnail.file` be written without a temporary variable per hop.
     */
    fun getOrNull(target: Any?, field: String): Any? = if (target == null) null else get(target, field)
    fun getObjectOrNull(target: Any?, field: String): Any? = getOrNull(target, field)

    /**
     * The declared type of a public field, or null when the field is absent.
     *
     * Needed where a field changed shape between TDLib releases and the caller
     * must build a value the bundled schema actually accepts.
     */
    fun fieldType(target: Any, field: String): Class<*>? = runCatching {
        target.javaClass.getField(field).type
    }.getOrNull()

    /**
     * Builds a TdApi function (a `Function` subclass) by class name with the
     * given fields.
     *
     * The return type is deliberately `TdApi.Function<TdApi.Object>` (rather than
     * `TdApi.Function<*>`) so that `Client.execute(query)` can infer its type
     * parameter `T`. The cast is safe: every request type in the schema extends
     * `TdApi.Function<TdApi.Object>`.
     *
     * @throws IllegalArgumentException when [name] is not a request type.
     */
    @Suppress("UNCHECKED_CAST")
    fun fn(name: String, vararg fields: Pair<String, Any?>): TdApi.Function<TdApi.Object> {
        val obj = new(name)
        require(obj is TdApi.Function<*>) { "$name is not a TdApi.Function" }
        for (field in fields) setIfPresent(obj, field.first, field.second)
        return obj as TdApi.Function<TdApi.Object>
    }

    /** Convenience: builds a plain TdApi object (not a Function) with fields. */
    fun obj(name: String, vararg fields: Pair<String, Any?>): Any {
        val obj = new(name)
        for (field in fields) setIfPresent(obj, field.first, field.second)
        return obj
    }

    fun isFunction(value: Any?): Boolean = value is TdApi.Function<*>
}