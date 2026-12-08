import {TestBed} from '@angular/core/testing';
import {describe, expect, it, vi} from 'vitest';

import {ReaderAnnotationService} from '../features/annotations/annotation-renderer.service';
import {ReaderWordAlignmentService} from '../features/translation/word-alignment.service';
import {ReaderStateService} from '../state/reader-state.service';
import {EpubStreamingService} from './epub-streaming.service';
import {ReaderEventService} from './event.service';
import {ReaderViewManagerService} from './view-manager.service';

// TODO(seam): The view manager requires a real Foliate custom element, DOM selection APIs,
// and streaming book factory hooks to cover its navigation and annotation branches honestly.
describe.skip('ReaderViewManagerService', () => {
  it('needs a DOM and foliate harness for view creation, navigation, and streaming flows', () => {
    expect.hasAssertions();
  });
});

describe('ReaderViewManagerService tap-to-turn wiring', () => {
  it('disables tap-to-turn while the reader is scrolled', () => {
    const state: { tapToTurnPage: boolean; flow: 'paginated' | 'scrolled' } = {
      tapToTurnPage: true,
      flow: 'paginated',
    };
    const eventService = {initialize: vi.fn(), destroy: vi.fn()};
    TestBed.configureTestingModule({
      providers: [
        ReaderViewManagerService,
        {provide: ReaderAnnotationService, useValue: {}},
        {provide: ReaderEventService, useValue: eventService},
        {provide: ReaderWordAlignmentService, useValue: {}},
        {provide: EpubStreamingService, useValue: {}},
        {provide: ReaderStateService, useValue: {state: () => state}},
      ],
    });
    const service = TestBed.inject(ReaderViewManagerService);

    service.createView(document.createElement('div'));

    const callbacks = eventService.initialize.mock.calls[0][1];
    expect(callbacks.isTapToTurnEnabled()).toBe(true);
    state.flow = 'scrolled';
    expect(callbacks.isTapToTurnEnabled()).toBe(false);
  });
});
