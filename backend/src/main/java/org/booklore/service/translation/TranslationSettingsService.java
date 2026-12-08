package org.booklore.service.translation;

import lombok.RequiredArgsConstructor;
import org.booklore.config.security.service.AuthenticationService;
import org.booklore.exception.ApiError;
import org.booklore.model.dto.BookLoreUser;
import org.booklore.model.dto.TranslationSettings;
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

    private final UserRepository userRepository;
    private final AuthenticationService authenticationService;

    @Transactional
    public TranslationSettings getCurrentUserSettings() {
        BookLoreUser user = authenticationService.getAuthenticatedUser();
        return getSettingsForUserId(user.getId());
    }

    @Transactional
    public TranslationSettings getSettingsForUserId(Long userId) {
        BookLoreUserEntity user = userRepository.findByIdWithSettings(userId)
                .orElseThrow(() -> ApiError.USER_NOT_FOUND.createException(userId));

        TranslationSettings settings = new TranslationSettings();
        settings.setDeeplApiKey(findSetting(user, UserSettingKey.DEEPL_API_KEY)
                .map(UserSettingEntity::getSettingValue)
                .orElse(null));
        return settings;
    }

    @Transactional
    public TranslationSettings updateCurrentUserSettings(TranslationSettings settings) {
        BookLoreUser user = authenticationService.getAuthenticatedUser();
        return updateSettingsForUserId(user.getId(), settings);
    }

    @Transactional
    public TranslationSettings updateSettingsForUserId(Long userId, TranslationSettings settings) {
        if (settings == null) {
            throw ApiError.INVALID_INPUT.createException("Translation settings cannot be null.");
        }

        BookLoreUserEntity user = userRepository.findByIdWithSettings(userId)
                .orElseThrow(() -> ApiError.USER_NOT_FOUND.createException(userId));

        String apiKey = settings.getDeeplApiKey();
        apiKey = apiKey == null ? "" : apiKey.trim();
        upsertSetting(user, UserSettingKey.DEEPL_API_KEY, apiKey);
        userRepository.save(user);

        TranslationSettings updated = new TranslationSettings();
        updated.setDeeplApiKey(apiKey);
        return updated;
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
