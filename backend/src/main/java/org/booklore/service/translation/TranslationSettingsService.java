package org.booklore.service.translation;

import lombok.RequiredArgsConstructor;
import org.booklore.config.security.service.AuthenticationService;
import org.booklore.exception.ApiError;
import org.booklore.model.dto.BookLoreUser;
import org.booklore.model.dto.TranslationSettings;
import org.booklore.model.dto.UpdateTranslationSettingsRequest;
import org.booklore.model.dto.settings.UserSettingKey;
import org.booklore.model.entity.BookLoreUserEntity;
import org.booklore.model.entity.UserSettingEntity;
import org.booklore.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
@RequiredArgsConstructor
public class TranslationSettingsService {

    private static final int MAX_API_KEY_LENGTH = 512;

    private final UserRepository userRepository;
    private final AuthenticationService authenticationService;

    @Transactional(readOnly = true)
    public TranslationSettings getCurrentUserSettings() {
        BookLoreUser user = authenticationService.getAuthenticatedUser();
        return getSettingsForUserId(user.getId());
    }

    @Transactional(readOnly = true)
    public TranslationSettings getSettingsForUserId(Long userId) {
        BookLoreUserEntity user = userRepository.findByIdWithSettings(userId)
                .orElseThrow(() -> ApiError.USER_NOT_FOUND.createException(userId));

        TranslationSettings settings = new TranslationSettings();
        settings.setConfigured(findSetting(user, UserSettingKey.DEEPL_API_KEY)
                .map(UserSettingEntity::getSettingValue)
                .map(value -> !value.isBlank())
                .orElse(false));
        return settings;
    }

    @Transactional
    public TranslationSettings updateCurrentUserSettings(UpdateTranslationSettingsRequest request) {
        BookLoreUser user = authenticationService.getAuthenticatedUser();
        return updateSettingsForUserId(user.getId(), request);
    }

    @Transactional
    public TranslationSettings updateSettingsForUserId(Long userId, UpdateTranslationSettingsRequest request) {
        if (request == null) {
            throw ApiError.GENERIC_BAD_REQUEST.createException("Translation settings cannot be null.");
        }

        BookLoreUserEntity user = userRepository.findByIdWithSettings(userId)
                .orElseThrow(() -> ApiError.USER_NOT_FOUND.createException(userId));

        String apiKey = request.getDeeplApiKey();
        apiKey = apiKey == null ? "" : apiKey.trim();
        if (apiKey.length() > MAX_API_KEY_LENGTH) {
            throw ApiError.GENERIC_BAD_REQUEST.createException("DeepL API key is too long.");
        }
        if (apiKey.indexOf('\n') >= 0 || apiKey.indexOf('\r') >= 0) {
            throw ApiError.GENERIC_BAD_REQUEST.createException("DeepL API key contains invalid characters.");
        }

        upsertSetting(user, UserSettingKey.DEEPL_API_KEY, apiKey);
        userRepository.save(user);

        TranslationSettings updated = new TranslationSettings();
        updated.setConfigured(!apiKey.isBlank());
        return updated;
    }

    @Transactional(readOnly = true)
    public String getRequiredApiKeyForCurrentUser() {
        BookLoreUser user = authenticationService.getAuthenticatedUser();
        return getRequiredApiKey(user.getId());
    }

    @Transactional(readOnly = true)
    public String getRequiredApiKey(Long userId) {
        return findApiKey(userId)
                .orElseThrow(() -> ApiError.GENERIC_BAD_REQUEST.createException("DeepL API key is not configured."));
    }

    @Transactional(readOnly = true)
    public Optional<String> findApiKey(Long userId) {
        BookLoreUserEntity user = userRepository.findByIdWithSettings(userId)
                .orElseThrow(() -> ApiError.USER_NOT_FOUND.createException(userId));
        return findSetting(user, UserSettingKey.DEEPL_API_KEY)
                .map(UserSettingEntity::getSettingValue)
                .filter(value -> value != null && !value.isBlank());
    }

    private Optional<UserSettingEntity> findSetting(BookLoreUserEntity user, UserSettingKey key) {
        return user.getSettings().stream()
                .filter(setting -> key.getDbKey().equals(setting.getSettingKey()))
                .findFirst();
    }

    private void upsertSetting(BookLoreUserEntity user, UserSettingKey key, String value) {
        UserSettingEntity setting = findSetting(user, key)
                .orElseGet(() -> {
                    UserSettingEntity newSetting = new UserSettingEntity();
                    newSetting.setUser(user);
                    newSetting.setSettingKey(key.getDbKey());
                    user.getSettings().add(newSetting);
                    return newSetting;
                });
        setting.setSettingValue(value);
    }
}
