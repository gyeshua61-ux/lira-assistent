package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private val WorkspaceBackground = Color(0xFF08090B)
private val WorkspaceSurface = Color(0xFF17191D)
private val WorkspaceSurfaceLight = Color(0xFF24272D)
private val WorkspaceText = Color(0xFFF0F1F3)
private val WorkspaceSecondary = Color(0xFFAEB3BC)
private val WorkspaceMuted = Color(0xFF777D87)
private val WorkspaceAccent = Color(0xFF5478D8)
private val WorkspaceError = Color(0xFFE28A8A)

private enum class WorkspaceTab(val label: String) {
    TASKS("Tareas"), PROJECTS("Proyectos"), NOTES("Notas"), MEMORIES("Memoria")
}

private fun JSONArray?.toWorkspaceObjects(): List<JSONObject> {
    if (this == null) return emptyList()
    return buildList {
        for (index in 0 until length()) {
            optJSONObject(index)?.let { add(it) }
        }
    }
}

@Composable
fun LiraGroupWorkspaceSection(
    groupId: String,
    modifier: Modifier = Modifier,
    onBack: () -> Unit
) {
    var workspace by remember(groupId) { mutableStateOf(JSONObject()) }
    var activeTab by remember(groupId) { mutableStateOf(WorkspaceTab.TASKS) }
    var isLoading by remember(groupId) { mutableStateOf(true) }
    var isSaving by remember(groupId) { mutableStateOf(false) }
    var busyTaskId by remember(groupId) { mutableStateOf("") }
    var showTaskDialog by remember(groupId) { mutableStateOf(false) }
    var showProjectDialog by remember(groupId) { mutableStateOf(false) }
    var taskTitle by remember(groupId) { mutableStateOf("") }
    var taskDescription by remember(groupId) { mutableStateOf("") }
    var projectName by remember(groupId) { mutableStateOf("") }
    var projectDescription by remember(groupId) { mutableStateOf("") }
    var projectRepository by remember(groupId) { mutableStateOf("") }
    var statusMessage by remember(groupId) { mutableStateOf("") }
    var errorMessage by remember(groupId) { mutableStateOf("") }

    val tasks = workspace.optJSONArray("tasks").toWorkspaceObjects()
    val projects = workspace.optJSONArray("projects").toWorkspaceObjects()
    val notes = workspace.optJSONArray("notes").toWorkspaceObjects()
    val memories = workspace.optJSONArray("memories").toWorkspaceObjects()

    fun loadWorkspace() {
        isLoading = true
        errorMessage = ""
        LiraGroupAssistantApi.getWorkspace(groupId) { result ->
            isLoading = false
            result.onSuccess { response ->
                val data = response.result as? JSONObject
                if (data == null) {
                    errorMessage = "El servidor devolvió un espacio de trabajo no válido."
                } else {
                    workspace = data
                }
            }.onFailure { error ->
                errorMessage = error.message ?: "No se pudo cargar el espacio compartido."
            }
        }
    }

    fun createTask() {
        val title = taskTitle.trim()
        if (title.isBlank() || isSaving) return
        isSaving = true
        errorMessage = ""
        LiraGroupAssistantApi.createTask(
            groupId = groupId,
            title = title,
            description = taskDescription.trim()
        ) { result ->
            isSaving = false
            result.onSuccess {
                taskTitle = ""
                taskDescription = ""
                showTaskDialog = false
                statusMessage = "Tarea añadida al espacio compartido."
                loadWorkspace()
            }.onFailure { error ->
                errorMessage = error.message ?: "No se pudo crear la tarea."
            }
        }
    }

    fun createProject() {
        val name = projectName.trim()
        if (name.isBlank() || isSaving) return
        isSaving = true
        errorMessage = ""
        LiraGroupAssistantApi.createProject(
            groupId = groupId,
            name = name,
            description = projectDescription.trim(),
            repository = projectRepository.trim().takeIf { it.isNotBlank() }
        ) { result ->
            isSaving = false
            result.onSuccess {
                projectName = ""
                projectDescription = ""
                projectRepository = ""
                showProjectDialog = false
                statusMessage = "Proyecto añadido al espacio compartido."
                loadWorkspace()
            }.onFailure { error ->
                errorMessage = error.message ?: "No se pudo crear el proyecto."
            }
        }
    }

    fun completeTask(taskId: String) {
        if (busyTaskId.isNotBlank()) return
        busyTaskId = taskId
        errorMessage = ""
        LiraGroupAssistantApi.completeTask(groupId, taskId) { result ->
            busyTaskId = ""
            result.onSuccess { response ->
                val payload = response.result as? JSONObject
                if (payload?.optBoolean("completed", true) == false) {
                    errorMessage = payload?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: "No se encontró esa tarea."
                } else {
                    statusMessage = "Tarea marcada como completada."
                    loadWorkspace()
                }
            }.onFailure { error ->
                errorMessage = error.message ?: "No se pudo completar la tarea."
            }
        }
    }

    LaunchedEffect(groupId) { loadWorkspace() }

    Column(
        modifier = modifier.fillMaxSize().background(WorkspaceBackground)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Volver", color = WorkspaceSecondary) }
            Column(Modifier.weight(1f)) {
                Text("ESPACIO COMPARTIDO", color = WorkspaceText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("Datos de trabajo de esta comunidad", color = WorkspaceMuted, fontSize = 10.sp)
            }
            TextButton(onClick = { loadWorkspace() }, enabled = !isLoading) {
                Text("Actualizar", color = WorkspaceAccent)
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            WorkspaceCount("Tareas", tasks.size, Modifier.weight(1f))
            WorkspaceCount("Proyectos", projects.size, Modifier.weight(1f))
            WorkspaceCount("Notas", notes.size, Modifier.weight(1f))
            WorkspaceCount("Recuerdos", memories.size, Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            WorkspaceTab.values().forEach { tab ->
                val selected = activeTab == tab
                Surface(
                    modifier = Modifier.clickable { activeTab = tab },
                    color = if (selected) WorkspaceAccent else WorkspaceSurface,
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text(
                        tab.label,
                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp),
                        color = if (selected) Color.White else WorkspaceSecondary,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    )
                                    }
            }
        }

        Spacer(Modifier.height(9.dp))
        if (statusMessage.isNotBlank()) {
            Text(statusMessage, color = WorkspaceSecondary, fontSize = 11.sp)
        }
        if (errorMessage.isNotBlank()) {
            Text(errorMessage, color = WorkspaceError, fontSize = 11.sp)
        }

        if (isLoading) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = WorkspaceAccent)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(9.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                when (activeTab) {
                    WorkspaceTab.TASKS -> {
                        item { WorkspaceAction("Crear tarea", !isSaving) { showTaskDialog = true } }
                        if (tasks.isEmpty()) item { WorkspaceEmpty("Todavía no hay tareas compartidas.") }
                        items(tasks, key = { it.optString("id") }) { task ->
                            val taskId = task.optString("id")
                            WorkspaceTaskCard(task, busyTaskId == taskId) { completeTask(taskId) }
                        }
                    }
                    WorkspaceTab.PROJECTS -> {
                        item { WorkspaceAction("Crear proyecto", !isSaving) { showProjectDialog = true } }
                        if (projects.isEmpty()) item { WorkspaceEmpty("Todavía no hay proyectos compartidos.") }
                        items(projects, key = { it.optString("id") }) { project ->
                            WorkspaceRecord(
                                title = project.optString("name", "Proyecto"),
                                body = project.optString("description"),
                                footer = listOf(
                                    project.optString("status"),
                                    project.optString("repository")
                                ).filter { it.isNotBlank() }.joinToString(" · ")
                            )
                        }
                    }
                    WorkspaceTab.NOTES -> {
                        item {
                            WorkspaceInfo("Pídele a LIRA que guarde o actualice una nota en la conversación. Después pulsa Actualizar para verla aquí.")
                        }
                        if (notes.isEmpty()) item { WorkspaceEmpty("Todavía no hay notas guardadas.") }
                        items(notes, key = { it.optString("id") }) { note ->
                            WorkspaceRecord(
                                title = note.optString("createdAt", "Nota compartida"),
                                body = note.optString("text"),
                                footer = note.optString("projectId").takeIf { it.isNotBlank() }?.let { "Proyecto: $it" }.orEmpty()
                            )
                        }
                    }
                    WorkspaceTab.MEMORIES -> {
                        item {
                            WorkspaceInfo("Los recuerdos se guardan o actualizan hablando con LIRA. Esta memoria pertenece a la comunidad, no a las cuentas privadas de sus miembros.")
                        }
                        if (memories.isEmpty()) item { WorkspaceEmpty("Todavía no hay recuerdos compartidos.") }
                        items(memories, key = { it.optString("id") }) { memory ->
                            WorkspaceRecord(
                                title = "${memory.optString("category", "general")} · Importancia ${memory.optInt("importance", 5)}/10",
                                body = memory.optString("content"),
                                footer = memory.optString("updatedAt").takeIf { it.isNotBlank() }?.let { "Actualizado: $it" }.orEmpty()
                            )
                        }
                    }
                }
            }
        }
    }

    if (showTaskDialog) {
        AlertDialog(
            onDismissRequest = { if (!isSaving) showTaskDialog = false },
            title = { Text("Nueva tarea compartida") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(taskTitle, { taskTitle = it.take(200) }, label = { Text("Título") }, singleLine = true)
                    OutlinedTextField(taskDescription, { taskDescription = it.take(5000) }, label = { Text("Descripción") }, minLines = 2, maxLines = 4)
                }
            },
            confirmButton = {
                TextButton(onClick = { createTask() }, enabled = taskTitle.isNotBlank() && !isSaving) {
                    Text(if (isSaving) "Guardando…" else "Crear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTaskDialog = false }, enabled = !isSaving) { Text("Cancelar") }
            }
        )
    }

    if (showProjectDialog) {
        AlertDialog(
            onDismissRequest = { if (!isSaving) showProjectDialog = false },
            title = { Text("Nuevo proyecto compartido") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(projectName, { projectName = it.take(200) }, label = { Text("Nombre") }, singleLine = true)
                    OutlinedTextField(projectDescription, { projectDescription = it.take(5000) }, label = { Text("Descripción") }, minLines = 2, maxLines = 4)
                    OutlinedTextField(projectRepository, { projectRepository = it.take(500) }, label = { Text("Repositorio (opcional)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = { createProject() }, enabled = projectName.isNotBlank() && !isSaving) {
                    Text(if (isSaving) "Guardando…" else "Crear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showProjectDialog = false }, enabled = !isSaving) { Text("Cancelar") }
            }
        )
    }
}

@Composable
private fun WorkspaceCount(label: String, count: Int, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.background(WorkspaceSurface, RoundedCornerShape(11.dp)).padding(7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(count.toString(), color = WorkspaceText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(label, color = WorkspaceMuted, fontSize = 9.sp, maxLines = 1)
    }
}

@Composable
private fun WorkspaceAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = WorkspaceAccent),
        shape = RoundedCornerShape(12.dp)
    ) { Text(label, color = Color.White) }
}

@Composable
private fun WorkspaceEmpty(message: String) {
    Text(
        message,
        modifier = Modifier.fillMaxWidth().background(WorkspaceSurface, RoundedCornerShape(12.dp)).padding(16.dp),
        color = WorkspaceMuted,
        fontSize = 11.sp
    )
}

@Composable
private fun WorkspaceInfo(message: String) {
    Text(
        message,
        modifier = Modifier.fillMaxWidth().background(WorkspaceSurfaceLight, RoundedCornerShape(12.dp)).padding(13.dp),
        color = WorkspaceSecondary,
        fontSize = 11.sp,
        lineHeight = 16.sp
    )
}

@Composable
private fun WorkspaceTaskCard(task: JSONObject, isBusy: Boolean, onComplete: () -> Unit) {
    val title = task.optString("title", "Tarea")
    val description = task.optString("description")
    val status = task.optString("status", "pending")
    Column(
        modifier = Modifier.fillMaxWidth().background(WorkspaceSurface, RoundedCornerShape(13.dp)).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), color = WorkspaceText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(if (status == "completed") "Completada" else "Pendiente", color = WorkspaceAccent, fontSize = 9.sp)
        }
        if (description.isNotBlank()) Text(description, color = WorkspaceSecondary, fontSize = 11.sp, lineHeight = 16.sp)
        if (status != "completed") {
            TextButton(onClick = onComplete, enabled = !isBusy) {
                Text(if (isBusy) "Actualizando…" else "Marcar como completada", color = WorkspaceAccent)
            }
        }
    }
}

@Composable
private fun WorkspaceRecord(title: String, body: String, footer: String) {
    Column(
        modifier = Modifier.fillMaxWidth().background(WorkspaceSurface, RoundedCornerShape(13.dp)).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, color = WorkspaceAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        if (body.isNotBlank()) Text(body, color = WorkspaceText, fontSize = 12.sp, lineHeight = 18.sp)
        if (footer.isNotBlank()) Text(footer, color = WorkspaceMuted, fontSize = 9.sp)
    }
}
