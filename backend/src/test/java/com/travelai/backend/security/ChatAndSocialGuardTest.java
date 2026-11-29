package com.travelai.backend.security;

import com.travelai.backend.controller.ChatController;
import com.travelai.backend.controller.FollowController;
import com.travelai.backend.controller.NotificationController;
import com.travelai.backend.controller.PeopleController;
import com.travelai.backend.entity.ChatMessage;
import com.travelai.backend.repository.ChatMessageRepository;
import com.travelai.backend.repository.FollowRepository;
import com.travelai.backend.repository.NotificationRepository;
import com.travelai.backend.repository.UserRepository;
import com.travelai.backend.service.ChatDeliveryService;
import com.travelai.backend.service.NotificationPublisher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatAndSocialGuardTest {

    @BeforeEach
    void bindActor() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute("travelai.actor", new SessionService.Actor(10L, "ADMIN"));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    @AfterEach
    void clearActor() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void chatControllerRejectsNullPayloadAndSavesOnlyUnreadIncomingMessages() {
        ChatMessageRepository chatRepo = Mockito.mock(ChatMessageRepository.class);
        ChatDeliveryService delivery = Mockito.mock(ChatDeliveryService.class);
        ChatController controller = new ChatController(chatRepo, delivery);

        assertEquals(400, assertThrows(ResponseStatusException.class, () -> controller.send(null)).getStatusCode().value());

        ChatMessage incomingUnread = ChatMessage.builder().id(1L).senderId(20L).receiverId(10L).isRead(false).build();
        ChatMessage incomingRead = ChatMessage.builder().id(2L).senderId(20L).receiverId(10L).isRead(true).build();
        ChatMessage outgoing = ChatMessage.builder().id(3L).senderId(10L).receiverId(20L).isRead(false).build();
        when(chatRepo.findBySenderIdAndReceiverIdOrReceiverIdAndSenderIdOrderByCreatedAtAsc(20L, 10L, 10L, 20L))
                .thenReturn(List.of(incomingUnread, incomingRead, outgoing));

        controller.markConversationRead(10L, 20L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ChatMessage>> savedCaptor = ArgumentCaptor.forClass(List.class);
        verify(chatRepo).saveAll(savedCaptor.capture());
        assertEquals(1, savedCaptor.getValue().size());
        assertEquals(1L, savedCaptor.getValue().get(0).getId());
    }

    @Test
    void followPeopleAndNotificationControllersGuardInvalidInputs() {
        FollowController followController = new FollowController(
                Mockito.mock(FollowRepository.class),
                Mockito.mock(NotificationPublisher.class),
                Mockito.mock(UserRepository.class)
        );
        assertEquals(400, followController.toggleFollow(null).getStatusCode().value());
        assertEquals(400, followController.getStats(0L).getStatusCode().value());

        UserRepository userRepo = Mockito.mock(UserRepository.class);
        when(userRepo.findAll()).thenReturn(List.of());
        PeopleController peopleController = new PeopleController(userRepo);
        assertEquals(404, assertThrows(ResponseStatusException.class, () -> peopleController.get(0L)).getStatusCode().value());
        assertEquals(0, peopleController.search("a".repeat(250)).size());

        NotificationRepository notiRepo = Mockito.mock(NotificationRepository.class);
        when(notiRepo.findById(999L)).thenReturn(Optional.empty());
        NotificationController notiController = new NotificationController(notiRepo, Mockito.mock(NotificationPublisher.class));
        assertEquals(400, notiController.create(null).getStatusCode().value());
        assertEquals(404, assertThrows(ResponseStatusException.class, () -> notiController.delete(999L)).getStatusCode().value());
    }
}
