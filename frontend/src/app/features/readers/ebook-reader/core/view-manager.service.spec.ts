import {TestBed} from '@angular/core/testing';
import {afterEach, describe, expect, it, vi} from 'vitest';

import {ReaderAnnotationService} from '../features/annotations/annotation-renderer.service';
import {ChapterTranslationService} from '../features/translation/chapter-translation.service';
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

describe('ReaderViewManagerService wiring', () => {
  afterEach(() => TestBed.resetTestingModule());

  function configure(state: { tapToTurnPage: boolean; flow: 'paginated' | 'scrolled' }) {
    const eventService = {initialize: vi.fn(), destroy: vi.fn()};
    type TapFn = (
      doc: Document,
      x: number,
      y: number,
      index: number,
      view: unknown,
      translate: (extraction: unknown) => unknown
    ) => boolean;
    const alignment = {
      handleTap: vi.fn<TapFn>(() => true),
      handleSelection: vi.fn(() => true),
      clear: vi.fn(),
      clearPreview: vi.fn(),
    };
    const chapterTranslation = {
      translateParagraph: vi.fn(() => Promise.resolve(null)),
      cancelPending: vi.fn(),
    };
    TestBed.configureTestingModule({
      providers: [
        ReaderViewManagerService,
        {provide: ReaderAnnotationService, useValue: {}},
        {provide: ReaderEventService, useValue: eventService},
        {provide: ReaderWordAlignmentService, useValue: alignment},
        {provide: ChapterTranslationService, useValue: chapterTranslation},
        {provide: EpubStreamingService, useValue: {}},
        {provide: ReaderStateService, useValue: {state: () => state}},
      ],
    });
    const service = TestBed.inject(ReaderViewManagerService);
    service.createView(document.createElement('div'));
    const callbacks = eventService.initialize.mock.calls[0][1];
    return {callbacks, alignment, chapterTranslation};
  }

  it('disables tap-to-turn while scrolled and keeps swipe navigation in scrolled flow', () => {
    const state: { tapToTurnPage: boolean; flow: 'paginated' | 'scrolled' } = {
      tapToTurnPage: true,
      flow: 'paginated',
    };
    const {callbacks} = configure(state);

    expect(callbacks.isTapToTurnEnabled()).toBe(true);
    expect(callbacks.isSwipeNavigationEnabled()).toBe(false);
    state.flow = 'scrolled';
    expect(callbacks.isTapToTurnEnabled()).toBe(false);
    expect(callbacks.isSwipeNavigationEnabled()).toBe(true);
  });

  it('delegates word taps to the alignment service and the paragraph translator', () => {
    const {callbacks, alignment, chapterTranslation} = configure({tapToTurnPage: true, flow: 'paginated'});
    const doc = document.implementation.createHTMLDocument('book');
    const extraction = {element: doc.createElement('p'), text: 'Hello', chunks: [], leadingTrim: 0};

    expect(callbacks.onWordTap(doc, 12, 34, 5)).toBe(true);

    expect(alignment.handleTap).toHaveBeenCalledWith(doc, 12, 34, 5, expect.anything(), expect.any(Function));
    const [, , , , view, translate] = alignment.handleTap.mock.calls[0];
    expect((view as HTMLElement).tagName.toLowerCase()).toBe('foliate-view');
    translate(extraction);
    expect(chapterTranslation.translateParagraph).toHaveBeenCalledWith(extraction);
  });

  it('cancels the pending translation when a text selection starts', () => {
    const {callbacks, alignment, chapterTranslation} = configure({tapToTurnPage: true, flow: 'paginated'});
    const doc = document.implementation.createHTMLDocument('book');
    const range = doc.createRange();

    expect(callbacks.onWordSelection(doc, range, 3)).toBe(true);

    expect(chapterTranslation.cancelPending).toHaveBeenCalledTimes(1);
    expect(alignment.handleSelection).toHaveBeenCalledWith(doc, range, 3, expect.anything());
  });

  it('wires the full and preview clear callbacks', () => {
    const {callbacks, alignment, chapterTranslation} = configure({tapToTurnPage: true, flow: 'paginated'});

    callbacks.clearWordHighlight();
    callbacks.clearWordPreview();

    expect(alignment.clear).toHaveBeenCalledTimes(1);
    expect(chapterTranslation.cancelPending).toHaveBeenCalledTimes(1);
    expect(alignment.clearPreview).toHaveBeenCalledTimes(1);
  });
});
