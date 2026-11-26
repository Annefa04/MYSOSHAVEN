
@file:DependsOn("io.ktor:ktor-client-core:2.3.0")
@file:DependsOn("io.ktor:ktor-client-cio:2.3.0")
import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import kotlinx.coroutines.runBlocking

runBlocking {
    val client = HttpClient(CIO)
    val query = "[out:json];node(around:5000,3.1390,101.6869);out 1;"
    val response = client.get("https://overpass-api.de/api/interpreter") {
        header("User-Agent", "MySOSHaven/1.0 (Student Project)")
        url {
            parameters.append("data", query)
        }
    }
    println(response.status)
    println(response.bodyAsText())
}
