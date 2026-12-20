package com.eliceo.offlineai.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ChatSession(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<ChatMessage>
)

class ChatStorage(context: Context) {

    private val storageFile = File(context.applicationContext.filesDir, FILE_NAME)

    fun loadAll(): List<ChatSession> {
        if (!storageFile.exists()) return emptyList()
        return try {
            val root = JSONArray(storageFile.readText())
            val sessions = mutableListOf<ChatSession>()
            for (i in 0 until root.length()) {
                val obj = root.getJSONObject(i)
                val msgArray = obj.optJSONArray("messages") ?: JSONArray()
                val messages = mutableListOf<ChatMessage>()
                for (j in 0 until msgArray.length()) {
                    val m = msgArray.getJSONObject(j)
                    messages.add(
                        ChatMessage(
                            id = m.getString("id"),
                            text = m.getString("text"),
                            isUser = m.getBoolean("isUser"),
                            isQueued = false
                        )
                    )
                }
                sessions.add(
                    ChatSession(
                        id = obj.getString("id"),
                        title = obj.getString("title"),
                        updatedAt = obj.optLong("updatedAt", 0L),
                        messages = messages
                    )
                )
            }
            sessions.sortedByDescending { it.updatedAt }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to load chats", e)
            emptyList()
        }
    }

    fun saveAll(sessions: List<ChatSession>) {
        try {
            val root = JSONArray()
            for (session in sessions) {
                val msgArray = JSONArray()
                for (msg in session.messages) {
                    msgArray.put(
                        JSONObject().apply {
                            put("id", msg.id)
                            put("text", msg.text)
                            put("isUser", msg.isUser)
                        }
                    )
                }
                root.put(
                    JSONObject().apply {
                        put("id", session.id)
                        put("title", session.title)
                        put("updatedAt", session.updatedAt)
                        put("messages", msgArray)
                    }
                )
            }
            storageFile.writeText(root.toString())
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to save chats", e)
        }
    }

    private companion object {
        const val TAG = "ChatStorage"
        const val FILE_NAME = "chats.json"
    }
}
