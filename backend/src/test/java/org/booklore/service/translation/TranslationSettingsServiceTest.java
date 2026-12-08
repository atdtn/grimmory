package org.booklore.service.translation;

import org.booklore.config.security.service.AuthenticationService;
import org.booklore.exception.APIException;
import org.booklore.model.dto.TranslationSettings;
import org.booklore.model.dto.UpdateTranslationSettingsRequest;
import org.booklore.model.dto.settings.UserSettingKey;
import org.booklore.model.entity.BookLoreUserEntity;
import org.booklore.model.entity.UserSettingEntity;
import org.booklore.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TranslationSettingsServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private AuthenticationService authenticationService;

    private TranslationSettingsService service;

    @BeforeEach
    void setUp() {
        service = new TranslationSettingsService(userRepository, authenticationService);
    }

    @Test
    @DisplayName("Should mark read-only settings lookups as read-only transactions")
    void readSettings_shouldUseReadOnlyTransactions() throws NoSuchMethodException {
        Transactional current = TranslationSettingsService.class
                .getMethod("getCurrentUserSettings").getAnnotation(Transactional.class);
        Transactional forUser = TranslationSettingsService.class
                .getMethod("getSettingsForUserId", Long.class).getAnnotation(Transactional.class);

        assertTrue(current.readOnly());
        assertTrue(forUser.readOnly());
    }

    @Test
    @DisplayName("Should report the key as not configured when no setting is stored")
    void getSettingsForUserId_whenNoSetting_shouldReportNotConfigured() {
        BookLoreUserEntity user = new BookLoreUserEntity();
        user.setId(1L);
        user.setSettings(new HashSet<>());
        when(userRepository.findByIdWithSettings(1L)).thenReturn(Optional.of(user));

        TranslationSettings settings = service.getSettingsForUserId(1L);

        assertFalse(settings.isConfigured());
    }

    @Test
    @DisplayName("Should never expose the stored key, only the configured flag")
    void getSettingsForUserId_whenKeyStored_shouldOnlyExposeConfiguredFlag() {
        BookLoreUserEntity user = new BookLoreUserEntity();
        user.setId(1L);
        user.setSettings(new HashSet<>());
        user.getSettings().add(UserSettingEntity.builder()
                .user(user)
                .settingKey(UserSettingKey.DEEPL_API_KEY.getDbKey())
                .settingValue("secret-key")
                .build());
        when(userRepository.findByIdWithSettings(1L)).thenReturn(Optional.of(user));

        TranslationSettings settings = service.getSettingsForUserId(1L);

        assertTrue(settings.isConfigured());
        assertEquals(1, TranslationSettings.class.getDeclaredFields().length);
        assertEquals("configured", TranslationSettings.class.getDeclaredFields()[0].getName());
    }

    @Test
    @DisplayName("Should trim and persist the DeepL API key")
    void updateSettingsForUserId_shouldTrimAndPersistApiKey() {
        BookLoreUserEntity user = new BookLoreUserEntity();
        user.setId(1L);
        user.setSettings(new HashSet<>());
        when(userRepository.findByIdWithSettings(1L)).thenReturn(Optional.of(user));

        UpdateTranslationSettingsRequest update = new UpdateTranslationSettingsRequest();
        update.setDeeplApiKey("  new-key  ");

        TranslationSettings result = service.updateSettingsForUserId(1L, update);

        assertTrue(result.isConfigured());
        assertTrue(user.getSettings().stream()
                .anyMatch(setting -> UserSettingKey.DEEPL_API_KEY.getDbKey().equals(setting.getSettingKey())
                        && "new-key".equals(setting.getSettingValue())));
        verify(userRepository).save(user);
    }

    @Test
    @DisplayName("Should clear the key when the request value is blank")
    void updateSettingsForUserId_whenBlankKey_shouldClear() {
        BookLoreUserEntity user = new BookLoreUserEntity();
        user.setId(1L);
        user.setSettings(new HashSet<>());
        user.getSettings().add(UserSettingEntity.builder()
                .user(user)
                .settingKey(UserSettingKey.DEEPL_API_KEY.getDbKey())
                .settingValue("old")
                .build());
        when(userRepository.findByIdWithSettings(1L)).thenReturn(Optional.of(user));

        UpdateTranslationSettingsRequest update = new UpdateTranslationSettingsRequest();
        update.setDeeplApiKey("   ");

        TranslationSettings result = service.updateSettingsForUserId(1L, update);

        assertFalse(result.isConfigured());
        assertTrue(user.getSettings().stream()
                .anyMatch(setting -> UserSettingKey.DEEPL_API_KEY.getDbKey().equals(setting.getSettingKey())
                        && "".equals(setting.getSettingValue())));
    }

    @Test
    @DisplayName("Should reject a key containing line breaks")
    void updateSettingsForUserId_whenKeyHasLineBreak_shouldReject() {
        BookLoreUserEntity user = new BookLoreUserEntity();
        user.setId(1L);
        user.setSettings(new HashSet<>());
        when(userRepository.findByIdWithSettings(1L)).thenReturn(Optional.of(user));

        UpdateTranslationSettingsRequest update = new UpdateTranslationSettingsRequest();
        update.setDeeplApiKey("key\ninjected");

        assertThrows(APIException.class, () -> service.updateSettingsForUserId(1L, update));
    }

    @Test
    @DisplayName("Should reject translation when no key is configured")
    void getRequiredApiKey_whenMissing_shouldReject() {
        BookLoreUserEntity user = new BookLoreUserEntity();
        user.setId(1L);
        user.setSettings(new HashSet<>());
        when(userRepository.findByIdWithSettings(1L)).thenReturn(Optional.of(user));

        APIException thrown = assertThrows(APIException.class, () -> service.getRequiredApiKey(1L));

        assertEquals(400, thrown.getStatus().value());
    }
}
