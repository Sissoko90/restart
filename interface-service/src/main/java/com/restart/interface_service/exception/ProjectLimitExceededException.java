package com.restart.interface_service.exception;

import com.restart.interface_service.constants.CodeErreurInterface;

/**
 * Exception levée quand l'utilisateur atteint sa limite de projets.
 */
public class ProjectLimitExceededException extends BusinessException {

    public ProjectLimitExceededException(int maxProjects) {
        super("Limite de projets atteinte. Maximum autorisé: " + maxProjects,
                CodeErreurInterface.PRJ_LIMITE_ATTEINTE);
    }

    public ProjectLimitExceededException(String message) {
        super(message, CodeErreurInterface.PRJ_LIMITE_ATTEINTE);
    }
}
