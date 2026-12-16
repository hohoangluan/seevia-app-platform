package com.youreyes.app.ui.glasses

import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.youreyes.app.BuildConfig
import com.youreyes.app.core.AppConfig
import com.youreyes.app.core.UserErrors
import com.youreyes.app.core.UserFacingException
import com.youreyes.app.network.GlassesLinkPayload
import com.youreyes.app.network.DeviceApiClient
import com.youreyes.app.network.GlassesBleProvisioner
import com.youreyes.app.network.GlassesServerClient
import com.youreyes.app.network.matchesProvisioningTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything the user does with a pair of glasses, on one screen:
 *
 *  1. **Pair** a glasses serial to this account (`POST /api/v1/device/glasses/link`
 *     on the App Communication Server) so commands route to this phone.
 *  2. **See** which Wi-Fi the glasses are registered on, which firmware they run,
 *     and whether the server can reach them at all — read from Server Kính's
 *     `GET /device/status`.
 *  3. **Change** their Wi-Fi, either through the server's downlink or, when the
 *     glasses have already lost Wi-Fi, by talking to the board directly.
 *  4. **Update** their firmware over the air.
 *
 * Steps 2-4 talk to **Server Kính** (port 8000), not the server this screen's
 * pairing call goes to (8001). Two base URLs, two tokens, deliberately kept in
 * separate fields — see [GlassesLinkUiState].
 */
class GlassesLinkViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = AppConfig.prefs(application)
    private val glassesServer = GlassesServerClient()
    private val ble = GlassesBleProvisioner(application)

    private val _uiState = MutableStateFlow(loadInitialState())
    val uiState: StateFlow<GlassesLinkUiState> = _uiState.asStateFlow()

    private fun loadInitialState(): GlassesLinkUiState = GlassesLinkUiState(
        serverUrl = prefs.getString(AppConfig.KEY_BASE_URL, "") ?: "",
        bearerToken = prefs.getString(AppConfig.KEY_BEARER_TOKEN, "") ?: "",
        userId = prefs.getString(AppConfig.KEY_USER_ID, "") ?: "",
        pairedDeviceId = prefs.getString(AppConfig.KEY_PAIRED_GLASSES_ID, "") ?: "",
        // 🔴 Không còn là ô nhập. Người dùng chốt 2026-08-25: app chỉ phơi ra
        // ĐỔI WI-FI và CẬP NHẬT FIRMWARE. Một địa chỉ máy chủ và một chuỗi bí
        // mật không phải thứ người khiếm thị có lý do để gõ.
        //
        // Vẫn cho phép đè bằng `local.properties` lúc dựng (xem build.gradle.kts).
        glassesServerUrl = BuildConfig.GLASSES_SERVER_URL,
        glassesServerToken = BuildConfig.GLASSES_SERVER_TOKEN,
    )

    private var watch: Job? = null

    fun resume() {
        val saved = loadInitialState()
        val current = _uiState.value
        if (current.userId != saved.userId || current.pairedDeviceId != saved.pairedDeviceId ||
            current.serverUrl != saved.serverUrl || current.bearerToken != saved.bearerToken
        ) {
            watch?.cancel()
            _uiState.value = saved
        }
        if (_uiState.value.glassesDeviceId.isBlank() && _uiState.value.canRefreshStatus) {
            checkStatus(wait = false, recover = true)
        }
    }

    // A server default may be another person's glasses. Only look up an explicit,
    // configured id. Neither a status response nor a scan can create a pairing.
    fun checkConfigured() {
        val state = _uiState.value
        if (state.busy || state.isPaired || !state.statusConfigured) return
        val id = glassesId(BuildConfig.DEMO_GLASSES_DEVICE_ID)
        if (id.isBlank()) return
        _uiState.update { it.copy(isRefreshing = true, message = "", statusError = "") }
        watch = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                glassesServer.deviceStatus(state.glassesServerUrl, state.glassesServerToken, id)
            }
            val status = result.getOrNull()
            _uiState.update { current ->
                when {
                    status == null -> current.copy(isRefreshing = false, status = null,
                        statusError = statusFailure(result.exceptionOrNull()))
                    !status.matches(id) || status.conflictsWith(current.userId) -> current.copy(isRefreshing = false, status = null,
                        statusError = "Chưa xác minh được số cài sẵn. Hãy nhập số máy được cấp cho bạn.")
                    else -> current.copy(isRefreshing = false, status = status, accessDenied = false,
                        glassesDeviceId = id.removePrefix("glasses-"), wifiSsid = "", wifiPassword = "",
                        visibleNetworks = emptyList(), message = "Hãy đối chiếu số máy trước khi liên kết.")
                }
            }
        }
    }

    fun onGlassesDeviceIdChange(id: String) = _uiState.update {
        if (it.busy || it.glassesDeviceId == id) it
        else it.copy(glassesDeviceId = id, status = null, message = "", statusError = "",
            wifiPassword = "", wifiSsid = "", visibleNetworks = emptyList())
    }

    fun onDictation(heard: String?) {
        if (_uiState.value.busy) return
        val serial = heard?.let(::dictatedSerial)
        if (serial == null) {
            _uiState.update { it.copy(message = "Chưa đổi số máy. Đọc từng chữ số hoặc nhập bằng bàn phím.") }
            return
        }
        onGlassesDeviceIdChange(serial)
        _uiState.update { it.copy(message = "Nghe được số ${spokenSerial(serial)}. Chưa liên kết.") }
    }

    fun onWifiSsidChange(value: String) = _uiState.update { it.copy(wifiSsid = value) }
    fun onWifiPasswordChange(value: String) = _uiState.update { it.copy(wifiPassword = value) }

    fun link() {
        val state = _uiState.value
        if (!state.canConfirmLink || !sameOwner(state)) return

        val normalizedDeviceId = normalizedDeviceId(state.glassesDeviceId)
        _uiState.update { it.copy(isLoading = true, message = "Đang liên kết kính…") }
        viewModelScope.launch(Dispatchers.IO) {
            val result = DeviceApiClient().linkGlassesDevice(
                baseUrl = state.serverUrl.trimEnd('/'),
                bearerToken = state.bearerToken,
                payload = GlassesLinkPayload(
                    userId = state.userId.trim(),
                    deviceId = normalizedDeviceId,
                ),
            )

            if (!sameOwner(state)) return@launch
            if (result.getOrNull() == true) {
                prefs.edit { putString(AppConfig.KEY_PAIRED_GLASSES_ID, normalizedDeviceId) }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        message = "Đã liên kết kính số ${spokenSerial(normalizedDeviceId)}.",
                        glassesDeviceId = "",
                        pairedDeviceId = normalizedDeviceId,
                    )
                }
                checkStatus(wait = false, recover = true)
            } else {
                _uiState.update { it.copy(isLoading = false, message = "Chưa liên kết được. " + UserErrors.describe(result.exceptionOrNull(), UserErrors.Action.GLASSES_LINK)) }
            }
        }
    }

    fun unlink() {
        val state = _uiState.value
        if (!state.canUnlink || !sameOwner(state)) return

        _uiState.update { it.copy(isLoading = true, message = "Đang hủy liên kết...") }
        viewModelScope.launch(Dispatchers.IO) {
            val result = DeviceApiClient().unlinkGlassesDevice(
                baseUrl = state.serverUrl.trimEnd('/'),
                bearerToken = state.bearerToken,
                userId = state.userId.trim(),
            )

            if (!sameOwner(state)) return@launch
            if (result.isSuccess) {
                val unlinked = result.getOrThrow()
                // Clear the local record either way: even "unlinked: false" (nothing
                // server-side to clear) means this account is not paired right now,
                // so a stale local pairedDeviceId would be wrong either way.
                prefs.edit { remove(AppConfig.KEY_PAIRED_GLASSES_ID) }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        message = if (unlinked) {
                            "Đã hủy liên kết kính."
                        } else {
                            "Không có kính nào đang liên kết với tài khoản này."
                        },
                        pairedDeviceId = "", glassesDeviceId = "", accessDenied = false,
                        wifiPassword = "", wifiSsid = "", visibleNetworks = emptyList(),
                        status = null, statusError = "",
                    )
                }
            } else {
                _uiState.update { it.copy(isLoading = false, message = "Chưa hủy được liên kết. " + UserErrors.describe(result.exceptionOrNull())) }
            }
        }
    }

    private fun sameOwner(state: GlassesLinkUiState): Boolean =
        state.userId == prefs.getString(AppConfig.KEY_USER_ID, null)

    fun refreshStatus() = checkStatus(wait = false)
    fun watchConnection() = checkStatus(wait = true)

    fun stopWaiting() {
        if (!_uiState.value.isWaiting) return
        watch?.cancel()
        _uiState.update { it.copy(isWaiting = false, message = "Đã dừng chờ. Chọn Đọc lại tình trạng để kiểm tra.") }
    }

    private fun checkStatus(wait: Boolean, recover: Boolean = false) {
        val state = _uiState.value
        if (!state.canRefreshStatus) return
        val id = glassesId(state.effectiveDeviceId)
        _uiState.update { it.copy(isRefreshing = !wait, isWaiting = wait, statusError = "") }
        watch = viewModelScope.launch {
            suspend fun read() = withContext(Dispatchers.IO) {
                glassesServer.deviceStatus(state.glassesServerUrl, state.glassesServerToken, id)
            }
            val first = if (wait) null else read()
            val retry = first == null || (recover && state.shouldRecover(first))
            val result = if (retry) {
                _uiState.update { it.copy(isRefreshing = false, isWaiting = true, status = first?.getOrNull()) }
                waitForGlasses(::read, { delay(it) }) { attempt ->
                    _uiState.update { it.copy(message = "Đang chờ kính kết nối. Lần $attempt trong 3.") }
                }
            } else requireNotNull(first)
            val status = result.getOrNull()
            _uiState.update { current ->
                if (glassesId(current.effectiveDeviceId) != id || current.userId != state.userId) current
                else current.copy(
                    isRefreshing = false, isWaiting = false, status = status,
                    message = when {
                        !retry -> current.message
                        status?.conflictsWith(current.userId) == true -> ""
                        status?.known != true -> ""
                        status.online -> "Kính đã kết nối với máy chủ."
                        else -> "Chưa thấy kính kết nối. Kiểm tra nguồn và Wi-Fi rồi chọn Đọc lại tình trạng."
                    },
                    accessDenied = when {
                        status != null -> !status.known
                        result.exceptionOrNull()?.let(UserErrors::statusOf) in listOf(401, 403) -> true
                        else -> current.accessDenied
                    },
                    statusError = if (status == null) statusFailure(result.exceptionOrNull()) else "",
                    wifiSsid = current.wifiSsid.ifBlank {
                        if (current.targetsSavedGlasses && status?.conflictsWith(current.userId) == false) {
                            status.wifiSsid.orEmpty()
                        } else ""
                    },
                )
            }
        }
    }

    /** Ask the glasses (over the LAN) which networks they can actually see. */
    fun scanNetworks() {
        // Quét chỉ chạy được khi điện thoại đang nối vào SoftAP của kính —
        // đó là lúc kính mất mạng và người ta cần khai báo mạng mới. Địa chỉ
        // cố định, không còn là ô nhập.
        val host = GlassesLinkUiState.DEFAULT_SETUP_HOST
        if (_uiState.value.busy) return

        _uiState.update { it.copy(isScanning = true, message = "Đang hỏi kính xem có mạng nào...") }
        viewModelScope.launch(Dispatchers.IO) {
            glassesServer.localScan(host).fold(
                onSuccess = { networks ->
                    _uiState.update {
                        it.copy(
                            isScanning = false,
                            visibleNetworks = networks,
                            message = if (networks.isEmpty()) {
                                "Kính không thấy mạng 2.4 GHz nào."
                            } else {
                                "Kính thấy ${networks.size} mạng."
                            },
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isScanning = false,
                            message = "Không nối được tới kính. Hãy nối điện thoại vào Wi-Fi VisionCare-Setup (mật khẩu visioncare) rồi thử lại.",
                        )
                    }
                },
            )
        }
    }

    fun missingBluetoothPermissions(): List<String> =
        if (_uiState.value.status?.downlinkOpen == true || _uiState.value.bluetoothDenied) emptyList()
        else ble.missingPermissions()

    fun bluetoothDenied() {
        _uiState.update {
            it.copy(bluetoothDenied = true, message = "Chưa gửi mật khẩu. Bluetooth chưa được phép. " +
                "Nối điện thoại vào mạng cài đặt của kính rồi chọn Gửi qua mạng cài đặt của kính.")
        }
    }

    fun sendWifi() {
        val state = _uiState.value
        if (!state.canSendWifi || !sameOwner(state)) return

        _uiState.update { it.copy(isLoading = true, message = "Đang gửi cấu hình mạng...") }
        viewModelScope.launch(Dispatchers.IO) {
            // 🔴 TỰ chọn đường, không hỏi người dùng.
            //
            // Trước đây màn hình có một cặp nút "Qua máy chủ / Nối thẳng tới
            // kính" cộng một ô địa chỉ IP. Người dùng chốt bỏ, và bỏ được vì
            // điều kiện chọn đường là thứ MÁY biết chắc còn người thì phải đoán:
            //
            //   kính còn giữ kênh /events  -> đi qua máy chủ (kính ở đâu cũng tới)
            //   không                      -> kính đã mất mạng, đường duy nhất
            //                                 còn lại là SoftAP "VisionCare-Setup"
            //
            // 🔴 KHÔNG bỏ nhánh cục bộ đi. Đó là đường cứu hộ DUY NHẤT khi kính
            // mất mạng, và bỏ nó là lặp lại đúng lỗi `wifiProvisionClear()` bên
            // firmware: một đường cứu hộ được ghi trong tài liệu mà không tồn
            // tại trong mã.
            //
            // 🔴 ĐỔI 2026-08-26: BA đường, không phải hai. BLE chen vào GIỮA.
            //
            //   kính đang poll /downlink  -> qua máy chủ (kính ở đâu cũng tới)
            //   không, nhưng thấy BLE     -> BLE  (điện thoại GIỮ NGUYÊN mạng)
            //   không thấy BLE            -> SoftAP "VisionCare-Setup"
            //
            // Vì sao BLE đứng trên SoftAP: đường SoftAP bắt người dùng RỜI mạng
            // của họ để nối vào một mạng lạ không Internet, rồi nhớ quay lại.
            // Với người khiếm thị, "vào Cài đặt → Wi-Fi → chọn mạng lạ" là chỗ
            // bỏ cuộc. BLE không đụng tới mạng của điện thoại.
            //
            // Vì sao BLE KHÔNG đứng trên đường máy chủ: kính chỉ quảng bá BLE
            // khi nó KHÔNG có mạng, nên khi đường máy chủ dùng được thì BLE
            // chắc chắn không có gì để thấy — thử nó trước chỉ tốn 40 giây quét.
            //
            // 🔴 KHÔNG bỏ nhánh SoftAP đi. Nó là lưới cuối khi Bluetooth tắt,
            // máy không có BLE, hoặc người dùng từ chối quyền — và bỏ nó là lặp
            // lại đúng lỗi cũ: một đường cứu hộ có trong tài liệu mà không có
            // trong mã.
            val viaServer = state.status?.matches(state.effectiveDeviceId) == true && state.status.downlinkOpen
            val result = if (viaServer) {
                glassesServer.setWifi(
                    baseUrl = state.glassesServerUrl,
                    token = state.glassesServerToken,
                    deviceId = normalizedDeviceId(state.effectiveDeviceId),
                    ssid = state.wifiSsid.trim(),
                    password = state.wifiPassword,
                )
            } else {
                sendWifiOffline(glassesId(state.pairedDeviceId), state.wifiSsid.trim(), state.wifiPassword)
            }

            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            // Say what happens next, not just that it worked. The
                            // glasses go silent for ~20 s while they reboot onto
                            // the new network, and silence with no warning reads
                            // exactly like a device that has just died.
                            message = "Đã gửi cấu hình. Chưa xác nhận kính đã vào mạng.",
                            status = null,
                            // Never keep the password in memory longer than the
                            // request that needed it.
                            wifiPassword = "",
                        )
                    }
                    if (state.isPaired) watchConnection()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(isLoading = false, message = "Chưa đổi được Wi-Fi. " + UserErrors.describe(error, UserErrors.Action.WIFI))
                    }
                },
            )
        }
    }

    /**
     * Kính không còn giữ kênh xuống: thử BLE trước, rơi về SoftAP nếu không được.
     *
     * Trả về `Result` để chỗ gọi xử lý chung với đường máy chủ. Câu lỗi ở đây
     * cố ý nói NGƯỜI DÙNG PHẢI LÀM GÌ, không mô tả lỗi kỹ thuật — màn hình này
     * được đọc lên bằng TalkBack.
     */
    private suspend fun sendWifiOffline(id: String, ssid: String, password: String): Result<Unit> {
        val result = try {
            if (_uiState.value.bluetoothDenied && ble.missingPermissions().isNotEmpty()) {
                GlassesBleProvisioner.Result.MissingPermissions(ble.missingPermissions())
            } else {
                _uiState.update { it.copy(bluetoothDenied = false,
                    message = "Đang tìm kính số ${spokenSerial(id)} qua Bluetooth, tối đa 40 giây.") }
                ble.provision(id, ssid, password)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return Result.failure(UserFacingException("Chưa xác nhận được qua Bluetooth. Kiểm tra kính trước khi thử lại."))
        }
        return when (val r = result) {
            is GlassesBleProvisioner.Result.Saved -> Result.success(Unit)

            // 🔴 Ba ca dưới đây đều RƠI VỀ SoftAP chứ không báo lỗi. Người dùng
            // chỉ cần mạng được đổi; đường nào làm được thì đi đường đó.
            is GlassesBleProvisioner.Result.NotFound,
            is GlassesBleProvisioner.Result.Unavailable,
            is GlassesBleProvisioner.Result.MissingPermissions -> {
                _uiState.update {
                    it.copy(message = "Không thấy kính qua Bluetooth — thử qua mạng cài đặt...")
                }
                val host = GlassesLinkUiState.DEFAULT_SETUP_HOST
                val local = glassesServer.localStatus(host).getOrNull()
                if (!matchesProvisioningTarget(id, local?.deviceId)) {
                    val hint = if (r is GlassesBleProvisioner.Result.MissingPermissions) {
                        "Kiểm tra quyền Bluetooth hoặc nối điện thoại vào Wi-Fi cài đặt của kính."
                    } else "Nối điện thoại vào Wi-Fi cài đặt của đúng kính rồi thử lại."
                    return Result.failure(UserFacingException("Chưa nhận đúng số kính. Chưa gửi mật khẩu. $hint"))
                }
                glassesServer.localSetWifi(host, ssid, password)
            }

            // Ca này thì KHÔNG rơi về: BLE đã nối được và đã ghi, nên kính rất
            // có thể ĐÃ nhận và đang khởi động lại. Thử tiếp qua SoftAP lúc này
            // là gửi lần thứ hai vào một chiếc kính đang reboot — và câu báo sẽ
            // nói dối theo cả hai chiều. Nói đúng thứ ta biết.
            is GlassesBleProvisioner.Result.Failed -> Result.failure(UserFacingException(r.reason))
        }
    }

    fun updateFirmware() {
        val state = _uiState.value
        if (!state.canUpdateFirmware || !sameOwner(state)) return

        _uiState.update { it.copy(isUpdatingFirmware = true, message = "Đang báo kính cập nhật...") }
        viewModelScope.launch(Dispatchers.IO) {
            glassesServer.requestFirmwareUpdate(
                baseUrl = state.glassesServerUrl,
                token = state.glassesServerToken,
                deviceId = normalizedDeviceId(state.effectiveDeviceId),
            ).fold(
                onSuccess = { version ->
                    _uiState.update {
                        it.copy(
                            isUpdatingFirmware = false,
                            message = "Kính đang tải bản $version. Đừng tắt kính " +
                                "trong khoảng 1-2 phút tới.",
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(isUpdatingFirmware = false, message = "Chưa cập nhật được kính. " + UserErrors.describe(error))
                    }
                },
            )
        }
    }

    companion object {
        /** Server Kính's public address (Cloudflare tunnel), see `app_config.h`. */
        const val DEFAULT_GLASSES_SERVER_URL = "https://api.visioncare-host.uk"

        fun normalizedDeviceId(raw: String): String = glassesId(raw)
    }
}
