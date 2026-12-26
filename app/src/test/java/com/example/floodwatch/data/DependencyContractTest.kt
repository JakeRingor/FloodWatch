package com.example.floodwatch.data

import com.google.gson.Gson
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DependencyContractTest {
    private val profileJson = Json { ignoreUnknownKeys = true }

    private val weather = """
        {"main":{"temp":29.2,"humidity":85,"pressure":1008},
         "weather":[{"main":"Rain","description":"light rain"}],
         "wind":{"speed":3.4},"rain":{"1h":0.8}}
    """.trimIndent()

    @Test fun retrofitGsonAndKotlinAgreeOnHourlyRainfall() {
        val response = Gson().fromJson(weather, WeatherResponse::class.java)
        assertEquals(0.8, response.rain?.oneHour)
        assertEquals(Json.decodeFromString<WeatherResponse>(weather), response)
        assertEquals(85, response.main.humidity)
    }

    @Test fun weatherWithoutRainDoesNotInventAMeasurement() {
        val dry = weather.replace(""","rain":{"1h":0.8}""", "")
        assertNull(Gson().fromJson(dry, WeatherResponse::class.java).rain)
        assertNull(Json.decodeFromString<WeatherResponse>(dry).rain)
    }

    @Test fun residentProfileStillUsesStoredColumnNames() {
        val profile = profileJson.decodeFromString<UserProfile>(
            """{"id":"fixture","full_name":"Test Resident","phone_number":"123","future_column":true}"""
        )
        assertEquals("Test Resident", profile.fullName)
        assertEquals("123", profile.phoneNumber)
    }

    @Test fun profileResponseMustConfirmOneRowForTheRequestedResident() {
        val mine = UserProfile(id = "resident")
        val other = UserProfile(id = "other")
        assertEquals(mine, ProfileRepository.requireOwnedRow(mine.id, listOf(mine)))
        for (rows in listOf(emptyList(), listOf(other), listOf(mine, other), listOf(mine, mine))) {
            assertThrows(IllegalStateException::class.java) {
                ProfileRepository.requireOwnedRow(mine.id, rows)
            }
        }
    }
}
