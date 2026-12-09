package com.lira.ai

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore

object LiraFirestore {

    private val database: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance()
    }

    fun currentUserDocument(): DocumentReference? {
        val user = FirebaseAuth.getInstance().currentUser
            ?: return null

        return database
            .collection("users")
            .document(user.uid)
    }
}
