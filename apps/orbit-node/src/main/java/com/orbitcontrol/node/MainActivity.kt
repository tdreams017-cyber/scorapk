package com.orbitcontrol.node

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orbitcontrol.node.ui.OrbitNodeRoot
import com.orbitcontrol.node.ui.OrbitNodeViewModel

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val vm: OrbitNodeViewModel = viewModel()
      OrbitNodeRoot(vm)
    }
  }
}
