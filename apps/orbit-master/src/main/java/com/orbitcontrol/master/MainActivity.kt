package com.orbitcontrol.master

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orbitcontrol.master.core.OrbitMasterRoot
import com.orbitcontrol.master.core.OrbitMasterViewModel

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val vm: OrbitMasterViewModel = viewModel()
      OrbitMasterRoot(vm)
    }
  }
}
