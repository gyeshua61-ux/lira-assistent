package com.lira.ai

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

data class LiraUserProfile(
    val uid: String,
    val displayName: String,
    val email: String,
    val photoUrl: String?
)

object LiraFirestore {

    private val database: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance()
    }

    private val auth: FirebaseAuth
        get() = FirebaseAuth.getInstance()

    fun currentUserDocument(): DocumentReference? {
        val user = auth.currentUser ?: return null

        return database
            .collection("users")
            .document(user.uid)
    }

    fun saveCurrentUserProfile(
        displayName: String,
        callback: (Result<Unit>) -> Unit
    ) {
        val user = auth.currentUser

        if (user == null) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "Debes iniciar sesión en LIRA."
                    )
                )
            )
            return
        }

        val cleanName = displayName.trim()

        if (cleanName.isBlank()) {
            callback(
                Result.failure(
                    IllegalArgumentException(
                        "El nombre no puede estar vacío."
                    )
                )
            )
            return
        }

        val profile = hashMapOf<String, Any>(
            "uid" to user.uid,
            "displayName" to cleanName,
            "email" to (user.email ?: ""),
            "updatedAt" to FieldValue.serverTimestamp()
        )

        currentUserDocument()
            ?.set(profile, SetOptions.merge())
            ?.addOnSuccessListener {
                callback(Result.success(Unit))
            }
            ?.addOnFailureListener { error ->
                callback(Result.failure(error))
            }
            ?: callback(
                Result.failure(
                    IllegalStateException(
                        "No se pudo acceder al perfil."
                    )
                )
            )
    }

    fun getCurrentUserProfile(
        callback: (Result<LiraUserProfile?>) -> Unit
    ) {
        val user = auth.currentUser

        if (user == null) {
            callback(
                Result.failure(
                    IllegalStateException(
                        "Debes iniciar sesión en LIRA."
                    )
                )
            )
            return
        }

        currentUserDocument()
            ?.get()
            ?.addOnSuccessListener { document ->

                if (!document.exists()) {
                    callback(Result.success(null))
                    return@addOnSuccessListener
                }

                val profile = LiraUserProfile(
                    uid = user.uid,
                    displayName = document.getString("displayName")
                        ?: "",
                    email = document.getString("email")
                        ?: user.email.orEmpty(),
                    photoUrl = document.getString("photoUrl")
                )

                callback(Result.success(profile))
            }
            ?.addOnFailureListener { error ->
                callback(Result.failure(error))
            }
            ?: callback(
                Result.failure(
                    IllegalStateException(
                        "No se pudo acceder al perfil."
                    )
                )
            )
    }
}
