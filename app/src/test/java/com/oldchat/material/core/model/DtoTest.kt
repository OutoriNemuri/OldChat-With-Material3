package com.oldchat.material.core.model

import com.oldchat.material.core.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DtoTest {

    @Test
    fun `login result decodes real gateway response with checkin_days array`() {
        val raw = """
            {"id":1,"ok":true,"r":{
              "token":"tok","device_id":4686,"email":"a@b.c","coins":0,"pts":82,
              "auto_accept_group_invite":true,"checked_in_today":false,
              "checkin_streak":0,"checkin_days":[],"show_checkin_streak":true,
              "scratch_remaining":1,"presence_mode":"default","presence_text":"",
              "next_uid_change_at":0,"uid_code_updated_at":0,
              "user":{"user_id":614,"username":"alice","uid_code":"USR-000614",
                      "nickname":"Alice","reputation_score":100,"profile_ver":1}
            }}
        """.trimIndent()
        val r = AppJson.parseToJsonElement(raw).jsonObject.getValue("r")
        val v = AppJson.decodeFromJsonElement(LoginResult.serializer(), r)
        assertEquals("tok", v.token)
        assertEquals(614L, v.user.userId)
        assertEquals("Alice", v.user.displayName)
        assertTrue(v.checkinDays is JsonArray)
    }

    @Test
    fun `me result decodes checkin_days array and legacy numeric form`() {
        val arrayJson = """
            {"user":{"user_id":614,"username":"alice"},"email":"a@b.c","coins":0,"pts":82,
             "auto_accept_group_invite":true,"checked_in_today":false,
             "checkin_streak":0,"checkin_days":[1,2,3],"show_checkin_streak":true,"scratch_remaining":1}
        """.trimIndent()
        val a = AppJson.decodeFromString(MeResult.serializer(), arrayJson)
        assertEquals(614L, a.user.userId)
        assertEquals(3, (a.checkinDays as JsonArray).size)

        val intJson = """{"user":{"user_id":614},"checkin_days":12}"""
        val b = AppJson.decodeFromString(MeResult.serializer(), intJson)
        assertEquals("12", b.checkinDays.toString())
    }
}
