package com.orbitcontrol.master.core

import kotlinx.serialization.Serializable

@Serializable
sealed interface MasterRoute {
  @Serializable data object Splash : MasterRoute
  @Serializable data object Onboarding : MasterRoute
  @Serializable data object Login : MasterRoute
  @Serializable data object Register : MasterRoute
  @Serializable data object Dashboard : MasterRoute
  @Serializable data object Devices : MasterRoute
  @Serializable data object AddDevice : MasterRoute
  @Serializable data object DeviceDetails : MasterRoute
  @Serializable data object RemoteControl : MasterRoute
  @Serializable data object ScreenViewer : MasterRoute
  @Serializable data object FileManager : MasterRoute
  @Serializable data object AppManager : MasterRoute
  @Serializable data object Permissions : MasterRoute
  @Serializable data object DevicePolicies : MasterRoute
  @Serializable data object Notifications : MasterRoute
  @Serializable data object ActivityLogs : MasterRoute
  @Serializable data object Settings : MasterRoute
  @Serializable data object AccountManagement : MasterRoute
}
