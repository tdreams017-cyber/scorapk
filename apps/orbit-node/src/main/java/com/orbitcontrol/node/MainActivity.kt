package com.orbitcontrol.node

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.orbitcontrol.node.ui.OrbitNodeRoot

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val webClientId = getString(R.string.default_web_client_id)
    val databaseId = getString(R.string.firestore_database_id)
    setContent {
      OrbitNodeRoot(
        webClientId = webClientId,
        databaseId = databaseId
      )
    }
  }
}
