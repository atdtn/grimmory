import {Component, DestroyRef, inject, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FormsModule} from '@angular/forms';
import {InputText} from '@openng/optimus-ui/inputtext';
import {Button} from '@openng/optimus-ui/button';
import {Toast} from '@openng/optimus-ui/toast';
import {MessageService} from '@openng/optimus-ui/api';
import {TranslocoDirective, TranslocoService} from '@jsverse/transloco';
import {TranslationSettingsService} from '../translation-settings.service';

@Component({
  selector: 'app-translation-preferences',
  standalone: true,
  imports: [FormsModule, InputText, Button, Toast, TranslocoDirective],
  providers: [MessageService],
  templateUrl: './translation-preferences.component.html',
  styleUrl: './translation-preferences.component.scss'
})
export class TranslationPreferencesComponent {
  private readonly translationSettingsService = inject(TranslationSettingsService);
  private readonly messageService = inject(MessageService);
  private readonly t = inject(TranslocoService);
  private readonly destroyRef = inject(DestroyRef);

  readonly deeplApiKey = signal('');
  readonly configured = signal(false);
  readonly showApiKey = signal(false);

  constructor() {
    this.translationSettingsService.getSettings().pipe(
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: settings => this.configured.set(settings.configured ?? false),
      error: () => {
        this.messageService.add({
          severity: 'error',
          summary: this.t.translate('common.error'),
          detail: this.t.translate('settingsReader.translation.loadError')
        });
      }
    });
  }

  toggleShowApiKey(): void {
    this.showApiKey.update(visible => !visible);
  }

  placeholder(): string {
    return this.configured()
      ? this.t.translate('settingsReader.translation.replacePlaceholder')
      : this.t.translate('settingsReader.translation.deeplApiKeyPlaceholder');
  }

  saveApiKey(): void {
    const apiKey = this.deeplApiKey().trim();
    if (!apiKey) {
      return;
    }

    this.translationSettingsService.updateSettings({deeplApiKey: apiKey}).pipe(
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: settings => {
        this.configured.set(settings.configured ?? false);
        this.deeplApiKey.set('');
        this.messageService.add({
          severity: 'success',
          summary: this.t.translate('settingsReader.translation.saved'),
          detail: this.t.translate('settingsReader.translation.savedDetail')
        });
      },
      error: () => {
        this.messageService.add({
          severity: 'error',
          summary: this.t.translate('settingsReader.translation.saveFailed'),
          detail: this.t.translate('settingsReader.translation.saveFailedDetail')
        });
      }
    });
  }

  clearApiKey(): void {
    this.translationSettingsService.updateSettings({deeplApiKey: ''}).pipe(
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: settings => {
        this.configured.set(settings.configured ?? false);
        this.deeplApiKey.set('');
        this.messageService.add({
          severity: 'success',
          summary: this.t.translate('settingsReader.translation.cleared'),
          detail: this.t.translate('settingsReader.translation.clearedDetail')
        });
      },
      error: () => {
        this.messageService.add({
          severity: 'error',
          summary: this.t.translate('settingsReader.translation.saveFailed'),
          detail: this.t.translate('settingsReader.translation.saveFailedDetail')
        });
      }
    });
  }
}
