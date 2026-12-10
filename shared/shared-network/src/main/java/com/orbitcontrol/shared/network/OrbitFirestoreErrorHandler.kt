package com.orbitcontrol.shared.network

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
  CREATE("create"),
  UPDATE("update"),
  DELETE("delete"),
  LIST("list"),
  GET("get"),
  WRITE("write"),
}

fun handleFirestoreError(
  exception: Throwable,
  operationType: OperationType,
  path: String?
): String {
  val causes = generateSequence(exception) { it.cause }
  val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
    ?: causes.firstOrNull { it !is CancellationException }
    ?: exception

  val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()

  val providerInfoList = currentUser?.providerData?.map { provider ->
    JSONObject().apply {
      put("providerId", provider.providerId)
      put("email", provider.email)
    }
  } ?: emptyList()

  val authInfoJson = JSONObject().apply {
    put("userId", currentUser?.uid)
    put("email", currentUser?.email)
    put("emailVerified", currentUser?.isEmailVerified)
    put("tenantId", currentUser?.tenantId)
    put("providerInfo", JSONArray(providerInfoList))
  }

  val errorInfoJson = JSONObject().apply {
    put("error", rootError.message ?: rootError.toString())
    put("operationType", operationType.value)
    put("path", path)
    put("authInfo", authInfoJson)
  }

  val jsonString = errorInfoJson.toString()
  Log.e("FirestoreError", "Firestore Error: $jsonString")
  return jsonString
}

fun translateCloudErrorArabic(exception: Throwable): String {
  val root = generateSequence(exception) { it.cause }
    .firstOrNull { it is FirebaseFirestoreException }
    ?: generateSequence(exception) { it.cause }.lastOrNull()
    ?: exception
  if (root is FirebaseFirestoreException) {
    return when (root.code) {
      FirebaseFirestoreException.Code.PERMISSION_DENIED ->
        "تم رفض الوصول السحابي — تأكد من تسجيل الدخول بنفس حساب Google في كلا التطبيقين"
      FirebaseFirestoreException.Code.UNAVAILABLE ->
        "تعذّر الوصول إلى السحابة حالياً — تحقق من اتصال الإنترنت"
      FirebaseFirestoreException.Code.UNAUTHENTICATED ->
        "انتهت جلسة Google — يرجى إعادة تسجيل الدخول"
      FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
        "تم بلوغ حد الحصة السحابية اليومي — حاول لاحقاً"
      else -> root.localizedMessage ?: "تعذّر تنفيذ العملية السحابية"
    }
  }
  return root.localizedMessage ?: "تعذّر الاتصال بالخدمة السحابية"
}
