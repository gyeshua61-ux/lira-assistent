package com.lira.ai

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

data class LiraGroupGitHubStatus(
    val connected: Boolean,
    val accountLogin: String?,
    val selectedRepositoryCount: Int
)

data class LiraGroupGitHubRepository(
    val name: String,
    val fullName: String,
    val isPrivate: Boolean,
    val defaultBranch: String,
    val url: String
)

object LiraGroupGitHubApi {

    private const val BASE_URL =
        "https://lira-assistent-production-c3bb890d.up.railway.app"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun encode(value: String): String {
        require(value.isNotBlank()) {
            "El identificador no es válido."
        }

        return URLEncoder.encode(value, "UTF-8")
    }

    private fun groupPath(groupId: String): String {
        return "/api/groups/${encode(groupId)}/github"
    }

    fun connectGroup(
        groupId: String,
        callback: (Result<LiraGroupGitHubStatus>) -> Unit
    ) {
        request(
            "POST",
            groupPath(groupId) + "/connect",
            JSONObject()
        ) { result ->
            callback(
                result.map { parseStatus(it) }
            )
        }
    }

    fun getStatus(
        groupId: String,
        callback: (Result<LiraGroupGitHubStatus>) -> Unit
    ) {
        request(
            "GET",
            groupPath(groupId) + "/status"
        ) { result ->
            callback(
                result.map { parseStatus(it) }
            )
        }
    }

    fun getSelectedRepositories(
        groupId: String,
        callback: (Result<List<LiraGroupGitHubRepository>>) -> Unit
    ) {
        request(
            "GET",
            groupPath(groupId) + "/repositories"
        ) { result ->
            callback(
                result.map { parseRepositories(it) }
            )
        }
    }

    fun getAvailableRepositories(
        groupId: String,
        callback: (Result<List<LiraGroupGitHubRepository>>) -> Unit
    ) {
        request(
            "GET",
            groupPath(groupId) + "/repositories/available"
        ) { result ->
            callback(
                result.map { parseRepositories(it) }
            )
        }
    }

    fun selectRepositories(
        groupId: String,
        repositories: List<String>,
        callback: (Result<LiraGroupGitHubStatus>) -> Unit
    ) {
        val body = JSONObject().apply {
            put("repositories", JSONArray(repositories))
        }

        request(
            "POST",
            groupPath(groupId) + "/repositories/select",
            body
        ) { result ->
            callback(
                result.map { parseStatus(it) }
            )
        }
    }

    fun disconnectGroup(
        groupId: String,
        callback: (Result<Boolean>) -> Unit
    ) {
        request(
            "POST",
            groupPath(groupId) + "/disconnect",
            JSONObject()
        ) { result ->
            callback(
                result.map { true }
            )
        }
    }

    private fun parseStatus(
        response: JSONObject
    ): LiraGroupGitHubStatus {
        val result = response.optJSONObject("result")
            ?: throw Exception(
                "El estado de GitHub de la comunidad no es válido."
            )

        return LiraGroupGitHubStatus(
            connected = result.optBoolean("connected", false),
            accountLogin = result.optString("accountLogin")
                .takeIf { it.isNotBlank() && it != "null" },
            selectedRepositoryCount = result.optInt(
                "selectedRepositoryCount",
                0
            )
        )
    }

    private fun parseRepositories(
        response: JSONObject
    ): List<LiraGroupGitHubRepository> {
        val array = response.optJSONArray("result")
            ?: throw Exception(
                "La lista de repositorios no es válida."
            )
                    val repositories = mutableListOf<LiraGroupGitHubRepository>()

        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue

            val fullName = item.optString("fullName")
            if (fullName.isBlank()) continue

            repositories.add(
                LiraGroupGitHubRepository(
                    name = item.optString("name"),
                    fullName = fullName,
                    isPrivate = item.optBoolean("private", false),
                    defaultBranch = item.optString("defaultBranch"),
                    url = item.optString("url")
                )
            )
        }

        return repositories
    }

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        callback: (Result<JSONObject>) -> Unit
    ) {
        FirebaseTokenProvider.getToken { tokenResult ->

            val token = tokenResult.getOrElse { error ->
                callback(Result.failure(error))
                return@getToken
            }

            executor.execute {
                try {
                    val response = executeRequest(
                        method = method,
                        path = path,
                        body = body,
                        token = token
                    )

                    mainHandler.post {
                        callback(Result.success(response))
                    }
                } catch (error: Exception) {
                    mainHandler.post {
                        callback(Result.failure(error))
                    }
                }
            }
        }
    }

    private fun executeRequest(
        method: String,
        path: String,
        body: JSONObject?,
        token: String
    ): JSONObject {
        val connection = (
            URL("$BASE_URL$path").openConnection()
                as HttpURLConnection
            )

        try {
            connection.requestMethod = method
            connection.connectTimeout = 20000
            connection.readTimeout = 30000

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )

            if (body != null) {
                connection.doOutput = true

                connection.setRequestProperty(
                    "Content-Type",
                    "application/json; charset=utf-8"
                )

                OutputStreamWriter(
                    connection.outputStream,
                    Charsets.UTF_8
                ).use { writer ->
                    writer.write(body.toString())
                    writer.flush()
                }
            }

            val statusCode = connection.responseCode

            val stream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val responseText = stream?.use {
                BufferedReader(
                    InputStreamReader(it, Charsets.UTF_8)
                ).use { reader ->
                    reader.readText()
                }
            } ?: ""

            val responseJson = try {
                JSONObject(responseText)
            } catch (error: Exception) {
                throw Exception(
                    "El servidor devolvió una respuesta no válida."
                )
            }

            if (statusCode !in 200..299) {
                throw Exception(
                    responseJson.optString(
                        "error",
                        "Error de conexión con LIRA."
                    )
                )
            }

            if (!responseJson.optBoolean("success", false)) {
                throw Exception(
                    responseJson.optString(
                        "error",
                        "No se pudo completar la operación."
                    )
                )
            }

            return responseJson

        } finally {
            connection.disconnect()
        }
    }
}
private val GroupGitHubBlack = Color(0xFF08090B)
private val GroupGitHubGraphite = Color(0xFF17191D)
private val GroupGitHubCharcoal = Color(0xFF292C32)
private val GroupGitHubWhite = Color(0xFFF0F1F3)
private val GroupGitHubSilver = Color(0xFFAEB3BC)
private val GroupGitHubMuted = Color(0xFF777D87)
private val GroupGitHubSuccess = Color(0xFF9BC9A7)
private val GroupGitHubError = Color(0xFFFF7777)

@Composable
fun CommunityGitHubSection(
    groupId: String,
    canManageGroup: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        GitHubConnectionPanel()

        HorizontalDivider(
            color = GroupGitHubCharcoal,
            modifier = Modifier.padding(horizontal = 17.dp)
        )

        GroupGitHubRepositoriesPanel(
            groupId = groupId,
            canManageGroup = canManageGroup
        )
    }
}

@Composable
private fun GroupGitHubRepositoriesPanel(
    groupId: String,
    canManageGroup: Boolean
) {
    var status by remember(groupId) {
        mutableStateOf<LiraGroupGitHubStatus?>(null)
    }

    var selectedRepositories by remember(groupId) {
        mutableStateOf<List<LiraGroupGitHubRepository>>(emptyList())
    }

    var availableRepositories by remember(groupId) {
        mutableStateOf<List<LiraGroupGitHubRepository>>(emptyList())
    }

    var selectedNames by remember(groupId) {
                mutableStateOf<Set<String>>(emptySet())
    }

    var isLoading by remember(groupId) {
        mutableStateOf(false)
    }

    var isLoadingAvailable by remember(groupId) {
        mutableStateOf(false)
    }

    var isConnecting by remember(groupId) {
        mutableStateOf(false)
    }

    var isSaving by remember(groupId) {
        mutableStateOf(false)
    }

    var isDisconnecting by remember(groupId) {
        mutableStateOf(false)
    }

    var showDisconnectConfirmation by remember(groupId) {
        mutableStateOf(false)
    }

    var errorMessage by remember(groupId) {
        mutableStateOf("")
    }

    var noticeMessage by remember(groupId) {
        mutableStateOf("")
    }

    fun loadSelectedRepositories() {
        LiraGroupGitHubApi.getSelectedRepositories(groupId) { result ->
            result.onSuccess { repositories ->
                selectedRepositories = repositories
                selectedNames = repositories
                    .map { it.fullName }
                    .toSet()
            }.onFailure { error ->
                errorMessage = error.localizedMessage
                    ?: "No se pudieron consultar los repositorios seleccionados."
            }
        }
    }

    fun loadAvailableRepositories() {
        if (!canManageGroup) return

        isLoadingAvailable = true

        LiraGroupGitHubApi.getAvailableRepositories(groupId) { result ->
            isLoadingAvailable = false

            result.onSuccess { repositories ->
                availableRepositories = repositories
                errorMessage = ""
            }.onFailure { error ->
                errorMessage = error.localizedMessage
                    ?: "No se pudieron consultar los repositorios disponibles."
            }
        }
    }

    fun refreshData() {
        if (isLoading || groupId.isBlank()) return

        isLoading = true
        errorMessage = ""
        noticeMessage = ""

        LiraGroupGitHubApi.getStatus(groupId) { result ->
            isLoading = false

            result.onSuccess { currentStatus ->
                status = currentStatus

                if (currentStatus.connected) {
                    loadSelectedRepositories()

                    if (canManageGroup) {
                        loadAvailableRepositories()
                    }
                } else {
                    selectedRepositories = emptyList()
                    availableRepositories = emptyList()
                    selectedNames = emptySet()
                }
            }.onFailure { error ->
                errorMessage = error.localizedMessage
                    ?: "No se pudo consultar GitHub en esta comunidad."
            }
        }
    }

    LaunchedEffect(groupId, canManageGroup) {
        refreshData()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        Text(
            text = "GITHUB EN ESTA COMUNIDAD",
            color = GroupGitHubWhite,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = "Selecciona los repositorios que estarán disponibles para colaborar dentro de esta comunidad.",
            color = GroupGitHubSilver,
            fontSize = 12.sp,
            lineHeight = 18.sp
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    GroupGitHubGraphite,
                    RoundedCornerShape(14.dp)
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = "ESTADO DE LA COMUNIDAD",
                color = GroupGitHubMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )

            when {
                isLoading && status == null -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.height(19.dp),
                            color = GroupGitHubWhite,
                            strokeWidth = 2.dp
                        )

                        Text(
                            "Consultando integración...",
                            color = GroupGitHubSilver,
                            fontSize = 12.sp
                        )
                    }
                }

                status?.connected == true -> {
                    Text(
                        "GitHub vinculado",
                        color = GroupGitHubSuccess,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(
                        text = status?.accountLogin?.let { "@$it" }
                            ?: "Cuenta GitHub autorizada",
                        color = GroupGitHubWhite,
                        fontSize = 14.sp
                    )

                    Text(
                        text = "${status?.selectedRepositoryCount ?: 0} repositorios compartidos",
                        color = GroupGitHubSilver,
                        fontSize = 11.sp
                    )
                }

                status?.connected == false -> {
                    Text(
                        "GitHub todavía no está vinculado a esta comunidad.",
                        color = GroupGitHubSilver,
                        fontSize = 12.sp
                    )
                }

                else -> {
                    Text(
                        "Estado pendiente de consulta.",
                        color = GroupGitHubSilver,
                        fontSize = 12.sp
                    )
                }
            }
        }
                if (errorMessage.isNotBlank()) {
            Text(
                errorMessage,
                color = GroupGitHubError,
                fontSize = 12.sp
            )
        }

        if (noticeMessage.isNotBlank()) {
            Text(
                noticeMessage,
                color = GroupGitHubSuccess,
                fontSize = 12.sp
            )
        }

        if (canManageGroup) {
            if (status?.connected == true) {
                OutlinedButton(
                    onClick = { loadAvailableRepositories() },
                    enabled = !isLoadingAvailable && !isSaving,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(11.dp)
                ) {
                    Text(
                        if (isLoadingAvailable) {
                            "Actualizando repositorios..."
                        } else {
                            "Actualizar repositorios disponibles"
                        },
                        color = GroupGitHubWhite
                    )
                }

                Text(
                    "REPOSITORIOS DISPONIBLES",
                    color = GroupGitHubMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                when {
                    isLoadingAvailable && availableRepositories.isEmpty() -> {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .height(24.dp),
                            color = GroupGitHubWhite,
                            strokeWidth = 2.dp
                        )
                    }

                    availableRepositories.isEmpty() -> {
                        Text(
                            "No hay repositorios disponibles para mostrar. Actualiza la lista o revisa los permisos de la instalación GitHub.",
                            color = GroupGitHubMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }

                    else -> {
                        availableRepositories.forEach { repository ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        GroupGitHubGraphite,
                                        RoundedCornerShape(11.dp)
                                    )
                                    .padding(horizontal = 9.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = repository.fullName in selectedNames,
                                    onCheckedChange = { checked ->
                                        selectedNames =
                                            if (checked) {
                                                selectedNames + repository.fullName
                                            } else {
                                                selectedNames - repository.fullName
                                            }
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = GroupGitHubWhite,
                                        uncheckedColor = GroupGitHubMuted,
                                        checkmarkColor = GroupGitHubBlack
                                    )
                                )

                                Column(
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        repository.fullName,
                                        color = GroupGitHubWhite,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )

                                    Text(
                                        buildString {
                                            append(
                                                if (repository.isPrivate) {
                                                    "Privado"
                                                } else {
                                                    "Público"
                                                }
                                            )
                                            if (repository.defaultBranch.isNotBlank()) {
                                                append(" · ")
                                                append(repository.defaultBranch)
                                            }
                                        },
                                        color = GroupGitHubMuted,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        isSaving = true
                        errorMessage = ""
                        noticeMessage = ""

                        LiraGroupGitHubApi.selectRepositories(
                            groupId,
                            selectedNames.toList()
                        ) { result ->
                            isSaving = false

                            result.onSuccess { updatedStatus ->
                                status = updatedStatus
                                noticeMessage =
                                    "Selección de repositorios guardada."
                                loadSelectedRepositories()
                            }.onFailure { error ->
                                errorMessage = error.localizedMessage
                                    ?: "No se pudo guardar la selección."
                            }
                        }
                    },
                    enabled = !isSaving &&
                        !isLoadingAvailable &&
                        status?.connected == true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(11.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GroupGitHubWhite,
                        contentColor = GroupGitHubBlack
                    )
                ) {
                    Text(
                        if (isSaving) "Guardando selección..." else "Guardar repositorios",
                        fontWeight = FontWeight.SemiBold
                    )
                }

                OutlinedButton(
                    onClick = { showDisconnectConfirmation = true },
                    enabled = !isDisconnecting && !isSaving,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(11.dp)
                ) {
                    Text(
                        "Desconectar GitHub de esta comunidad",
                        color = GroupGitHubSilver
                    )
                }
            } else {
                Button(
                    onClick = {
                        isConnecting = true
                        errorMessage = ""
                        noticeMessage = ""

                        LiraGroupGitHubApi.connectGroup(groupId) { result ->
                            isConnecting = false

                            result.onSuccess { connectedStatus ->
                                status = connectedStatus
                                noticeMessage =
                                    "GitHub se vinculó a esta comunidad."
                                loadSelectedRepositories()
                                loadAvailableRepositories()
                            }.onFailure { error ->
                                errorMessage = error.localizedMessage
                                    ?: "No se pudo vincular GitHub a esta comunidad."
                            }
                        }
                    },
                    enabled = !isConnecting && !isLoading,
                    modifier = Modifier
                                            .fillMaxWidth()
                        .height(49.dp),
                    shape = RoundedCornerShape(11.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GroupGitHubWhite,
                        contentColor = GroupGitHubBlack
                    )
                ) {
                    Text(
                        if (isConnecting) {
                            "Vinculando comunidad..."
                        } else {
                            "Vincular GitHub a esta comunidad"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Text(
                    "Esta acción requiere que tu cuenta GitHub ya esté conectada y que seas administrador o propietario de la comunidad.",
                    color = GroupGitHubMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        } else if (status?.connected == true) {
            Text(
                "REPOSITORIOS COMPARTIDOS",
                color = GroupGitHubMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )

            if (selectedRepositories.isEmpty()) {
                Text(
                    "Todavía no hay repositorios compartidos en esta comunidad.",
                    color = GroupGitHubMuted,
                    fontSize = 12.sp
                )
            } else {
                selectedRepositories.forEach { repository ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                GroupGitHubGraphite,
                                RoundedCornerShape(11.dp)
                            )
                            .padding(12.dp)
                    ) {
                        Text(
                            repository.fullName,
                            color = GroupGitHubWhite,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        Text(
                            if (repository.isPrivate) "Privado" else "Público",
                            color = GroupGitHubMuted,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        } else if (status?.connected == false) {
            Text(
                "El administrador de esta comunidad todavía no ha vinculado GitHub.",
                color = GroupGitHubMuted,
                fontSize = 12.sp
            )
        }

        TextButton(
            onClick = { refreshData() },
            enabled = !isLoading && !isConnecting && !isSaving,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (isLoading) "Actualizando..." else "Actualizar estado",
                color = GroupGitHubSilver
            )
        }
    }

    if (showDisconnectConfirmation) {
        AlertDialog(
            onDismissRequest = {
                if (!isDisconnecting) {
                    showDisconnectConfirmation = false
                }
            },
            containerColor = GroupGitHubGraphite,
            title = {
                Text(
                    "Desconectar GitHub",
                    color = GroupGitHubWhite
                )
            },
            text = {
                Text(
                    "Se quitará la integración GitHub de esta comunidad y dejarán de compartirse sus repositorios.",
                    color = GroupGitHubSilver
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !isDisconnecting,
                    onClick = {
                        if (isDisconnecting) return@TextButton

                        isDisconnecting = true
                        errorMessage = ""
                        noticeMessage = ""

                        LiraGroupGitHubApi.disconnectGroup(
                            groupId
                        ) { result ->
                            isDisconnecting = false
                            showDisconnectConfirmation = false

                            result.onSuccess {
                                status = LiraGroupGitHubStatus(
                                    connected = false,
                                    accountLogin = null,
                                    selectedRepositoryCount = 0
                                )
                                selectedRepositories = emptyList()
                                availableRepositories = emptyList()
                                selectedNames = emptySet()
                                noticeMessage =
                                    "GitHub se desconectó de esta comunidad."
                            }.onFailure { error ->
                                errorMessage = error.localizedMessage
                                    ?: "No se pudo desconectar GitHub."
                            }
                        }
                    }
                ) {
                    Text(
                        if (isDisconnecting) {
                            "Desconectando..."
                        } else {
                            "Desconectar"
                        },
                        color = GroupGitHubError
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isDisconnecting,
                    onClick = {
                        showDisconnectConfirmation = false
                    }
                ) {
                    Text(
                        "Cancelar",
                        color = GroupGitHubSilver
                    )
                }
            }
        )
    }
}
