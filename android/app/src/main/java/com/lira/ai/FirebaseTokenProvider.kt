package com.lira.ai

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser

object FirebaseTokenProvider {

    private val auth: FirebaseAuth
        get() = FirebaseAuth.getInstance()

    fun getToken(
        forceRefresh: Boolean = false,
        onResult: (Result<String>) -> Unit
    ) {
        val user: FirebaseUser? = auth.currentUser

        if (user == null) {
            onResult(
                Result.failure(
                    IllegalStateException(
                        "Debes iniciar sesión para continuar."
                    )
                )
            )
            return
        }

        user.getIdToken(forceRefresh)
            .addOnSuccessListener { result ->
                val token = result.token

                if (token.isNullOrBlank()) {
                    onResult(
                        Result.failure(
                            IllegalStateException(
                                "Firebase no devolvió un token válido."
                            )
                        )
                    )
                } else {
                    onResult(Result.success(token))
                }
            }
            .addOnFailureListener { error ->
                onResult(Result.failure(error))
            }
    }
}
