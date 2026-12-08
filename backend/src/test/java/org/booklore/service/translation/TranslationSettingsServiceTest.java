package org.booklore.service.translation;

import org.booklore.config.security.service.AuthenticationService;
import org.booklore.model.dto.TranslationSettings;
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

import java.util.HashSet;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    @DisplayName("Should return a null API key when no setting is stored")
    void getSettingsForUserId_whenNoSetting_shouldReturnNullApiKey() {
        BookLoreUserEntity user = new BookLoreUserEntity();
        user.setId(1L);
        user.setSettings(new HashSet<>());
        when(userRepository.findByIdWithSettings(1L)).thenReturn(Optional.of(user));

        TranslationSettings settings = service.getSettingsForUserId(1L);

        assertNull(settings.getDeeplApiKey());
    }

    @Test
    @DisplayName("Should trim the DeepL API key when updating settings")
    void updateSettingsForUserId_shouldTrimApiKey() {
        BookLoreUserEntity user = new BookLoreUserEntity();
        user.setId(1L);
        user.setSettings(new HashSet<>());
        user.getSettings().add(UserSettingEntity.builder()
                .user(user)
                .settingKey(UserSettingKey.DEEPL_API_KEY.getDbKey())
                .settingValue("old")
                .build());
        when(userRepository.findByIdWithSettings(1L)).thenReturn(Optional.of(user));

        TranslationSettings update = new TranslationSettings();
        update.setDeeplApiKey("  new-key  ");

        TranslationSettings result = service.updateSettingsForUserId(1L, update);

        assertEquals("new-key", result.getDeeplApiKey());
        assertTrue(user.getSettings().stream()
                .anyMatch(setting -> UserSettingKey.DEEPL_API_KEY.getDbKey().equals(setting.getSettingKey())
                        && "new-key".equals(setting.getSettingValue())));
        verify(userRepository).save(user);
    }

    @Test
    @DisplayName("Should store an empty value when the API key is null")
    void updateSettingsForUserId_whenNullKey_shouldStoreEmptyValue() {
        BookLoreUserEntity user = new BookLoreUserEntity();
        user.setId(1L);
        user.setSettings(new HashSet<>());
        when(userRepository.findByIdWithSettings(1L)).thenReturn(Optional.of(user));

        TranslationSettings update = new TranslationSettings();
        update.setDeeplApiKey(null);

        TranslationSettings result = service.updateSettingsForUserId(1L, update);

        assertEquals("", result.getDeeplApiKey());
        assertTrue(user.getSettings().stream()
                .anyMatch(setting -> UserSettingKey.DEEPL_API_KEY.getDbKey().equals(setting.getSettingKey())
                        && "".equals(setting.getSettingValue())));
    }
}
