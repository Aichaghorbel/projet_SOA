package com.educampus.auth.exception;

public class UsernameAlreadyExistsException extends RuntimeException {

    public UsernameAlreadyExistsException(String username) {
        super("Nom d'utilisateur déjà utilisé : " + username);
    }
}
