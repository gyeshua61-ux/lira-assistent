package com.lira.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ProjectsBackground = Color(0xFF08090B)
private val ProjectsSurface = Color(0xFF15171B)
private val ProjectsSurfaceLight = Color(0xFF202329)
private val ProjectsWhite = Color(0xFFF0F1F3)
private val ProjectsMuted = Color(0xFFAEB3BC)
private val ProjectsBorder = Color(0xFF30343B)
private val ProjectsAccent = Color(0xFF7895FF)
private val ProjectsError = Color(0xFFFF7777)
private val ProjectsSuccess = Color(0xFF83CFA4)

private enum class ProjectsTab(val label: String) {
    DISCOVER("Descubrir"),
    MINE("Mis proyectos")
}

@Composable
fun ProjectsScreen(
    onBack: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {}
) {
    var selectedTab by remember {
        mutableStateOf(ProjectsTab.DISCOVER)
    }

    var searchText by remember {
        mutableStateOf("")
    }

    var projects by remember {
        mutableStateOf<List<LiraProject>>(emptyList())
    }

    var isLoading by remember {
        mutableStateOf(false)
    }

    // Cada consulta recibe un identificador. Solo la respuesta más reciente
    // puede actualizar la pantalla.
    var requestVersion by remember {
        mutableStateOf(0)
    }

    var errorMessage by remember {
        mutableStateOf("")
    }

    var noticeMessage by remember {
        mutableStateOf("")
    }

    var showEditor by remember {
        mutableStateOf(false)
    }

    var editorProject by remember {
        mutableStateOf<LiraProject?>(null)
    }

    var deletingProject by remember {
        mutableStateOf<LiraProject?>(null)
    }

    var isSaving by remember {
        mutableStateOf(false)
    }

    val changingPublication = remember {
        mutableStateListOf<String>()
    }

    fun loadProjects(preserveNotice: Boolean = false) {
        val requestId = requestVersion + 1
        requestVersion = requestId

        isLoading = true
        errorMessage = ""
        if (!preserveNotice) {
            noticeMessage = ""
        }

        val query = searchText.trim()
        val requestTab = selectedTab

        val callback: (Result<LiraProjectsResult>) -> Unit = { result ->
            // Una solicitud anterior nunca debe sobrescribir la pestaña
            // ni los resultados de una búsqueda más reciente.
            if (requestVersion == requestId) {
                isLoading = false

                result.fold(
                    onSuccess = { response ->
                        projects = response.projects
                    },
                    onFailure = { error ->
                        projects = emptyList()
                        noticeMessage = ""
                        errorMessage = error.localizedMessage
                            ?: "No se pudieron cargar los proyectos."
                    }
                )
            }
        }

        when (requestTab) {
            ProjectsTab.DISCOVER -> {
                LiraProjectsApi.discoverProjects(
                    query = query,
                    limit = 30,
                    callback = callback
                )
            }

            ProjectsTab.MINE -> {
                if (query.isBlank()) {
                    LiraProjectsApi.getProjects(callback)
                } else {
                    LiraProjectsApi.searchProjects(
                        query = query,
                        callback = callback
                    )
                }
            }
        }
    }

    fun changePublication(
        project: LiraProject,
        makePublic: Boolean
    ) {
        if (changingPublication.contains(project.id)) return

        changingPublication.add(project.id)
        noticeMessage = ""
        errorMessage = ""

        LiraProjectsApi.setProjectPublic(
            projectId = project.id,
            isPublic = makePublic
        ) { result ->
            changingPublication.remove(project.id)

            result.fold(
                onSuccess = { updated ->
                    projects = projects.map {
                        if (it.id == updated.id) updated else it
                    }

                    noticeMessage = if (updated.isPublic) {
                        "El proyecto ya está publicado en Descubrir."
                    } else {
                        "El proyecto ahora es privado."
                    }
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudo cambiar la visibilidad."
                }
            )
        }
    }

    fun saveProject(
        name: String,
        description: String,
        repository: String
    ) {
        if (isSaving) return

        isSaving = true
        errorMessage = ""
        noticeMessage = ""

        val currentProject = editorProject
        val cleanRepository = repository.trim()

        if (currentProject == null) {
            LiraProjectsApi.createProject(
                name = name,
                description = description,
                repository = cleanRepository
                    .takeIf { it.isNotBlank() }
            ) { result ->
                isSaving = false

                result.fold(
                    onSuccess = {
                        showEditor = false
                        editorProject = null
                        noticeMessage = "Proyecto creado."
                        loadProjects(preserveNotice = true)
                    },
                    onFailure = { error ->
                        errorMessage = error.localizedMessage
                            ?: "No se pudo crear el proyecto."
                    }
                )
            }
        } else {
            LiraProjectsApi.updateProject(
                projectId = currentProject.id,
                name = name,
                description = description,
                repository = cleanRepository
                    .takeIf { it.isNotBlank() },
                clearRepository = cleanRepository.isBlank()
            ) { result ->
                isSaving = false

                result.fold(
                    onSuccess = {
                        showEditor = false
                        editorProject = null
                        noticeMessage = "Proyecto actualizado."
                        loadProjects(preserveNotice = true)
                    },
                    onFailure = { error ->
                        errorMessage = error.localizedMessage
                            ?: "No se pudo actualizar el proyecto."
                    }
                )
            }
        }
    }

    fun deleteProject(project: LiraProject) {
        LiraProjectsApi.deleteProject(project.id) { result ->
            deletingProject = null

            result.fold(
                onSuccess = {
                    noticeMessage = "Proyecto eliminado."
                    loadProjects(preserveNotice = true)
                },
                onFailure = { error ->
                    errorMessage = error.localizedMessage
                        ?: "No se pudo eliminar el proyecto."
                }
            )
        }
    }

    LaunchedEffect(selectedTab) {
        loadProjects()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ProjectsBackground)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 18.dp,
                    vertical = 14.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "‹",
                color = ProjectsWhite,
                fontSize = 34.sp,
                modifier = Modifier
                    .clickable(onClick = onBack)
                    .padding(end = 16.dp)
            )

            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "Proyectos",
                    color = ProjectsWhite,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "Ideas y trabajo de la comunidad",
                    color = ProjectsMuted,
                    fontSize = 12.sp
                )
            }

            if (selectedTab == ProjectsTab.MINE) {
                Button(
                    onClick = {
                        editorProject = null
                        showEditor = true
                        errorMessage = ""
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ProjectsSurfaceLight,
                        contentColor = ProjectsWhite
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("+ Crear")
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .background(
                    ProjectsSurface,
                    RoundedCornerShape(16.dp)
                )
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ProjectsTab.values().forEach { tab ->
                val selected = selectedTab == tab

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            if (selected) ProjectsSurfaceLight
                            else Color.Transparent,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable {
                            if (selectedTab != tab) {
                                // Invalida cualquier respuesta de la pestaña anterior.
                                requestVersion += 1
                                isLoading = false
                                projects = emptyList()
                                errorMessage = ""
                                noticeMessage = ""
                                searchText = ""
                                selectedTab = tab
                            }
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tab.label,
                        color = if (selected) {
                            ProjectsWhite
                        } else {
                            ProjectsMuted
                        },
                        fontSize = 13.sp,
                        fontWeight = if (selected) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Normal
                        }
                    )
                                    }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchText,
                onValueChange = {
                    searchText = it
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = {
                    Text(
                        "Buscar proyectos",
                        color = ProjectsMuted
                    )
                },
                keyboardOptions = KeyboardOptions(
                    imeAction = ImeAction.Search
                ),
                keyboardActions = KeyboardActions(
                    onSearch = { loadProjects() }
                ),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = ProjectsWhite,
                    unfocusedTextColor = ProjectsWhite,
                    focusedBorderColor = ProjectsAccent,
                    unfocusedBorderColor = ProjectsBorder,
                    cursorColor = ProjectsAccent,
                    focusedPlaceholderColor = ProjectsMuted,
                    unfocusedPlaceholderColor = ProjectsMuted
                )
            )

            Spacer(modifier = Modifier.size(8.dp))

            Button(
                onClick = { loadProjects() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ProjectsSurfaceLight,
                    contentColor = ProjectsWhite
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Buscar")
            }
        }

        if (noticeMessage.isNotBlank()) {
            Text(
                text = noticeMessage,
                color = ProjectsSuccess,
                fontSize = 12.sp,
                modifier = Modifier.padding(
                    horizontal = 20.dp,
                    vertical = 8.dp
                )
            )
        }

        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = ProjectsAccent
                    )
                }
            }

            errorMessage.isNotBlank() -> {
                ProjectsLoadErrorState(
                    message = errorMessage,
                    onRetry = { loadProjects(preserveNotice = true) }
                )
            }

            projects.isEmpty() -> {
                EmptyProjectsState(
                    isDiscover = selectedTab == ProjectsTab.DISCOVER,
                    hasSearch = searchText.isNotBlank(),
                    onCreate = {
                        editorProject = null
                        showEditor = true
                    }
                )
            }

            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 18.dp,
                        vertical = 14.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(
                        items = projects,
                        key = { it.id }
                    ) { project ->
                        ProjectCard(
                            project = project,
                            isOwner = selectedTab == ProjectsTab.MINE,
                            isChangingPublication = changingPublication.contains(
                                project.id
                            ),
                            onPublicationChange = { makePublic ->
                                changePublication(project, makePublic)
                            },
                            onEdit = {
                                editorProject = project
                                showEditor = true
                                errorMessage = ""
                            },
                            onDelete = {
                                deletingProject = project
                            },
                            onOpenProfile = onOpenProfile
                        )
                    }
                }
            }
        }
    }
        if (showEditor) {
        ProjectEditorDialog(
            project = editorProject,
            isSaving = isSaving,
            onDismiss = {
                if (!isSaving) {
                                        showEditor = false
                    editorProject = null
                }
            },
            onSave = { name, description, repository ->
                saveProject(
                    name,
                    description,
                    repository
                )
            }
        )
    }

    deletingProject?.let { project ->
        AlertDialog(
            onDismissRequest = {
                deletingProject = null
            },
            containerColor = ProjectsSurface,
            title = {
                Text(
                    "Eliminar proyecto",
                    color = ProjectsWhite,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    "¿Quieres eliminar «${project.name}»? " +
                        "Esta operación no se puede deshacer.",
                    color = ProjectsMuted
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteProject(project)
                    }
                ) {
                    Text(
                        "Eliminar",
                        color = ProjectsError
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        deletingProject = null
                    }
                ) {
                    Text(
                        "Cancelar",
                        color = ProjectsWhite
                    )
                }
            }
        )
    }
}

@Composable
private fun ProjectsLoadErrorState(
    message: String,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "No se pudieron cargar los proyectos",
            color = ProjectsWhite,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold
        )

        Text(
            text = message,
            color = ProjectsMuted,
            fontSize = 12.sp,
            lineHeight = 18.sp
        )

        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(
                containerColor = ProjectsSurfaceLight,
                contentColor = ProjectsWhite
            ),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text("Reintentar")
        }
    }
}

@Composable
private fun ProjectCard(
    project: LiraProject,
    isOwner: Boolean,
    isChangingPublication: Boolean,
    onPublicationChange: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenProfile: (String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = ProjectsSurface
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 0.dp
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(
                            ProjectsSurfaceLight,
                            RoundedCornerShape(13.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = project.name
                            .firstOrNull()
                            ?.uppercase()
                            ?: "P",
                        color = ProjectsAccent,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.size(11.dp))

                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = project.name,
                        color = ProjectsWhite,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(
                        text = project.status
                            .replaceFirstChar { it.uppercase() },
                        color = ProjectsMuted,
                        fontSize = 11.sp
                    )
                }

                if (isOwner) {
                    if (isChangingPublication) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = ProjectsAccent,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Switch(
                            checked = project.isPublic,
                            onCheckedChange = onPublicationChange
                        )
                    }
                }
            }

            if (project.description.isNotBlank()) {
                Text(
                    text = project.description,
                    color = ProjectsMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }

            if (!project.repository.isNullOrBlank()) {
                Text(
                    text = "Repositorio: ${project.repository}",
                    color = ProjectsAccent,
                    fontSize = 12.sp
                )
            }

            if (isOwner) {
                Text(
                    text = if (project.isPublic) {
                        "Visible en Descubrir"
                    } else {
                        "Proyecto privado"
                    },
                    color = if (project.isPublic) {
                        ProjectsSuccess
                    } else {
                        ProjectsMuted
                    },
                    fontSize = 11.sp
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(onClick = onEdit) {
                        Text(
                            "Editar",
                            color = ProjectsWhite
                        )
                    }

                    TextButton(onClick = onDelete) {
                        Text(
                            "Eliminar",
                            color = ProjectsError
                        )
                    }
                }
            } else {
                val ownerId = project.ownerLiraId.orEmpty()
                val ownerName = project.ownerDisplayName
                    ?.takeIf { it.isNotBlank() }
                    ?: ownerId
                    .ifBlank { "Cuenta LIRA" }

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(27.dp)
                            .background(
                                ProjectsSurfaceLight,
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = ownerName
                                .firstOrNull()
                                ?.uppercase()
                                ?: "L",
                            color = ProjectsAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.size(8.dp))

                    Text(
                        text = ownerName,
                        color = ProjectsMuted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (ownerId.isNotBlank()) {
                                    Modifier.clickable {
                                        onOpenProfile(ownerId)
                                    }
                                } else {
                                    Modifier
                                }
                            )
                    )

                    if (ownerId.isNotBlank()) {
                        TextButton(
                            onClick = {
                                onOpenProfile(ownerId)
                            }
                        ) {
                            Text(
                                "Ver perfil",
                                color = ProjectsAccent,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
                                .firstOrNull()
                                ?.uppercase()
                                ?: "L",
                            color = ProjectsAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.size(8.dp))

                    Text(
                        text = ownerName,
                        color = ProjectsMuted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (ownerId.isNotBlank()) {
                                    Modifier.clickable {
                                        onOpenProfile(ownerId)
                                    }
                                } else {
                                    Modifier
                                }
                            )
                    )

                    if (ownerId.isNotBlank()) {
                        TextButton(
                            onClick = {
                                onOpenProfile(ownerId)
                            }
                        ) {
                            Text(
                                "Ver perfil",
                                color = ProjectsAccent,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyProjectsState(
    isDiscover: Boolean,
    hasSearch: Boolean,
    onCreate: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = 30.dp,
                vertical = 52.dp
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .background(
                    ProjectsSurface,
                    RoundedCornerShape(22.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (isDiscover) "⌕" else "+",
                color = ProjectsAccent,
                fontSize = 30.sp,
                fontWeight = FontWeight.Light
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
            text = when {
                hasSearch -> "No hay resultados"
                isDiscover -> "Todavía no hay proyectos públicos"
                else -> "Aún no tienes proyectos"
            },
            color = ProjectsWhite,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(7.dp))

        Text(
            text = when {
                hasSearch ->
                    "Prueba con otro nombre o descripción."
                isDiscover ->
                    "Cuando la comunidad publique proyectos, aparecerán aquí."
                else ->
                    "Crea tu primer proyecto y adminístralo desde este espacio."
            },
            color = ProjectsMuted,
            fontSize = 12.sp,
            lineHeight = 18.sp
        )

        if (!isDiscover && !hasSearch) {
            Spacer(modifier = Modifier.height(18.dp))

            Button(
                onClick = onCreate,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ProjectsSurfaceLight,
                    contentColor = ProjectsWhite
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Crear proyecto")
            }
        }
    }
}

@Composable
private fun ProjectEditorDialog(
    project: LiraProject?,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        description: String,
        repository: String
    ) -> Unit
) {
    var name by remember(project?.id) {
        mutableStateOf(project?.name.orEmpty())
    }

    var description by remember(project?.id) {
        mutableStateOf(project?.description.orEmpty())
    }

    var repository by remember(project?.id) {
        mutableStateOf(project?.repository.orEmpty())
    }

    val validName = name.trim().isNotBlank() &&
        name.trim().length <= 200

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ProjectsSurface,
        title = {
            Text(
                text = if (project == null) {
                    "Nuevo proyecto"
                } else {
                    "Editar proyecto"
                },
                color = ProjectsWhite,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = {
                        Text("Nombre")
                    },
                    supportingText = {
                        Text("${name.length}/200")
                    },
                    colors = projectFieldColors()
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = {
                        description = it
                    },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 5,
                    label = {
                        Text("Descripción")
                    },
                    supportingText = {
                        Text("${description.length}/5000")
                    },
                    colors = projectFieldColors()
                )

                OutlinedTextField(
                    value = repository,
                    onValueChange = {
                        repository = it
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = {
                        Text("Repositorio (opcional)")
                    },
                    supportingText = {
                        Text("${repository.length}/500")
                    },
                    colors = projectFieldColors()
                )

                if (!validName) {
                    Text(
                        text = "El nombre es obligatorio y admite hasta 200 caracteres.",
                        color = ProjectsError,
                        fontSize = 11.sp
                    )
                }

                if (description.length > 5000 ||
                    repository.length > 500
                ) {
                    Text(
                        text = "Revisa la longitud de los campos.",
                        color = ProjectsError,
                        fontSize = 11.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = validName &&
                    description.length <= 5000 &&
                    repository.length <= 500 &&
                    !isSaving,
                onClick = {
                    onSave(
                        name.trim(),
                        description.trim(),
                        repository.trim()
                    )
                }
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = ProjectsAccent,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        if (project == null) "Crear" else "Guardar",
                        color = ProjectsAccent
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isSaving,
                onClick = onDismiss
            ) {
                Text(
                    "Cancelar",
                    color = ProjectsMuted
                )
            }
        }
    )
}

@Composable
private fun projectFieldColors() =
    OutlinedTextFieldDefaults.colors(
        focusedTextColor = ProjectsWhite,
        unfocusedTextColor = ProjectsWhite,
        focusedBorderColor = ProjectsAccent,
        unfocusedBorderColor = ProjectsBorder,
        focusedLabelColor = ProjectsAccent,
        unfocusedLabelColor = ProjectsMuted,
        cursorColor = ProjectsAccent,
        focusedPlaceholderColor = ProjectsMuted,
        unfocusedPlaceholderColor = ProjectsMuted
    )
