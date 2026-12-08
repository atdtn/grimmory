import {Component, inject} from '@angular/core';
import {TranslocoDirective} from '@jsverse/transloco';
import {ReaderIconComponent} from '../../shared/icon.component';
import {TranslationSelectionService} from './translation-selection.service';

@Component({
  selector: 'app-translation-popover',
  standalone: true,
  imports: [TranslocoDirective, ReaderIconComponent],
  templateUrl: './translation-popover.component.html',
  styleUrl: './translation-popover.component.scss'
})
export class TranslationPopoverComponent {
  readonly translation = inject(TranslationSelectionService);

  get state() {
    return this.translation.state();
  }

  dismiss(): void {
    this.translation.dismiss();
  }
}
