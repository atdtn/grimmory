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
  readonly showApiKey = signal(false);
  private savedApiKey = '';

  constructor() {
    this.translationSettingsService.getSettings().pipe(
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: settings => {
        this.deeplApiKey.set(settings.deeplApiKey ?? '');
        this.savedApiKey = this.deeplApiKey();
      },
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

  saveApiKey(): void {
    if (this.deeplApiKey() === this.savedApiKey) {
      return;
    }

    this.translationSettingsService.updateSettings({deeplApiKey: this.deeplApiKey()}).pipe(
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: settings => {
        this.deeplApiKey.set(settings.deeplApiKey ?? '');
        this.savedApiKey = this.deeplApiKey();
        this.messageService.add({
          severity: 'success',
          summary: this.t.translate('settingsReader.translation.saved'),
          detail: this.t.translate('settingsReader.translation.savedDetail')
        });
      },
      error: () => {
        this.deeplApiKey.set(this.savedApiKey);
        this.messageService.add({
          severity: 'error',
          summary: this.t.translate('settingsReader.translation.saveFailed'),
          detail: this.t.translate('settingsReader.translation.saveFailedDetail')
        });
      }
    });
  }

  copyApiKey(): void {
    const key = this.deeplApiKey();
    if (!key) return;
    navigator.clipboard?.writeText(key);
  }
}
