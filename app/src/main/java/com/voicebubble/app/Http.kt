package com.voicebubble.app

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** Groq와 Claude가 같이 쓰는 인터넷 연결 */
internal object Http {

    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    fun json(body: JSONObject): RequestBody = body.toString().toRequestBody(JSON_TYPE)

    /**
     * 요청을 보내고 응답 본문을 돌려준다. 서버가 실패로 답하면 onError가 만든 예외를 던진다.
     * 코루틴이 취소되면(노란 버블을 눌러 취소) 요청도 바로 끊는다.
     */
    suspend fun send(request: Request, onError: (code: Int, body: String) -> Exception): String =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use { r ->
                            val body = r.body?.string().orEmpty()
                            if (!r.isSuccessful) throw onError(r.code, body)
                            body
                        }
                    }
                    if (cont.isActive) cont.resumeWith(result)
                }
            })
        }
}
