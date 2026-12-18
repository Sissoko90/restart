package com.restart.auth_service.service;

import com.restart.auth_service.event.UserCreatedEvent;
import com.restart.auth_service.event.UserLoggedInEvent;
import com.restart.auth_service.event.OAuth2ProfileCompletedEvent;

/**
 * Interface du service de publication d'événements Kafka
 */
public interface IEventPublisher {
    
    void publishUserCreated(UserCreatedEvent event);
    
    void publishUserLoggedIn(UserLoggedInEvent event);
    
    void publishOAuth2ProfileCompleted(OAuth2ProfileCompletedEvent event);
}
