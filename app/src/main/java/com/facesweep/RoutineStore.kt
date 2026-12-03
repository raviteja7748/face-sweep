package com.facesweep

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDate
import java.util.UUID

data class ProductEvent(val id: String, val name: String, val date: LocalDate, val started: Boolean) {
    constructor(name: String, date: LocalDate, started: Boolean) :
        this(UUID.randomUUID().toString(), name.trim(), date, started)
}

class RoutineStore(folder: File) {
    private val file = AtomicFile(File(folder, "routine.json"))
    private val lastGood = AtomicFile(File(folder, "routine.last-good.json"))

    fun list(): List<ProductEvent> = synchronized(routineLock) {
        try {
            parse(file.readFully(), strict = false)
        } catch (_: FileNotFoundException) {
            fallback()
        } catch (_: JSONException) {
            fallback()
        } catch (_: IllegalArgumentException) {
            fallback()
        }
    }

    private fun fallback(): List<ProductEvent> = try {
        parse(lastGood.readFully(), strict = false)
    } catch (_: FileNotFoundException) {
        emptyList()
    } catch (_: JSONException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    fun merge(additions: List<ProductEvent>) = synchronized(routineLock) {
        val existing = list()
        val events = (existing + additions).distinctBy { it.id }
        if (events != existing) save(events, existing)
    }

    fun update(event: ProductEvent) = synchronized(routineLock) {
        val existing = list()
        require(existing.any { it.id == event.id })
        save(existing.map { if (it.id == event.id) event else it }, existing)
    }

    fun delete(id: String) = synchronized(routineLock) {
        val existing = list()
        val remaining = existing.filterNot { it.id == id }
        if (remaining != existing) save(remaining, existing)
    }

    private fun save(events: List<ProductEvent>, existing: List<ProductEvent>) {
        val data = encode(events.sortedByDescending { it.date })
        parse(data)
        write(lastGood, encode(existing))
        write(file, data)
    }

    private fun write(target: AtomicFile, data: ByteArray) {
        val stream = target.startWrite()
        try {
            stream.write(data)
            target.finishWrite(stream)
        } catch (error: Exception) {
            target.failWrite(stream)
            throw error
        }
    }

    fun encode(events: List<ProductEvent>): ByteArray = JSONArray().apply {
        events.forEach { event ->
            put(JSONObject().put("id", event.id).put("name", event.name)
                .put("date", event.date.toString()).put("started", event.started))
        }
    }.toString().encodeToByteArray()

    fun parse(content: ByteArray, strict: Boolean = true): List<ProductEvent> {
        require(content.size <= MAX_ROUTINE_BYTES)
        val values = JSONArray(content.decodeToString())
        require(values.length() <= 10_000)
        return (0 until values.length()).mapNotNull { index ->
            val event = runCatching {
                val entry = values.getJSONObject(index)
                val id = entry.getString("id")
                val name = entry.getString("name")
                require(UUID.fromString(id).toString() == id && name.isNotBlank() && name.length <= 80)
                ProductEvent(id, name, LocalDate.parse(entry.getString("date")), entry.getBoolean("started"))
            }
            if (strict) event.getOrThrow() else event.getOrNull()
        }.let { events ->
            if (strict) require(events.map { it.id }.toSet().size == events.size)
            else require(values.length() == 0 || events.isNotEmpty())
            events.distinctBy { it.id }
        }
    }
}

internal const val MAX_ROUTINE_BYTES = 2 * 1024 * 1024

private val routineLock = Any()
