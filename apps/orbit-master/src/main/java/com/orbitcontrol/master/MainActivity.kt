package com.orbitcontrol.master

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.orbitcontrol.master.core.OrbitMasterRoot

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val webClientId = getString(R.string.default_web_client_id)
    val databaseId = getString(R.string.firestore_database_id)
    setContent {
      OrbitMasterRoot(webClientId = webClientId, databaseId = databaseId)
    }
  }
}
