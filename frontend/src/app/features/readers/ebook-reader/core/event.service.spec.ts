import {TestBed} from '@angular/core/testing';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';

import {ReaderAnnotationService} from '../features/annotations/annotation-renderer.service';
import {ReaderEventService, ViewEvent} from './event.service';
import {isTapToTurnEnabled as tapToTurnForState} from './view-manager.service';

interface TestView extends HTMLDivElement {
  isFixedLayout: boolean;
  addAnnotation: (annotation: {value: string}) => void;
  addAnnotationSpy: (annotation: {value: string}) => void;
}

interface RangeLike {
  toString: () => string;
  getBoundingClientRect: () => DOMRect;
  commonAncestorContainer: Node;
  startContainer: Node;
  endContainer: Node;
  intersectsNode: (node: Node) => boolean;
}

interface TestSelection {
  isCollapsed: boolean;
  rangeCount: number;
  getRangeAt: (index: number) => RangeLike;
  anchorNode: Node | null;
  focusNode: Node | null;
}

interface PrivateReaderEventService {
  longHoldTimeout: ReturnType<typeof setTimeout> | null;
  isNavigating: boolean;
  touchStartX: number;
  touchStartY: number;
  touchStartTime: number;
  selectionChangeTimeout: ReturnType<typeof setTimeout> | null;
  handleIframeClickMessage: (data: {
    type: 'iframe-click';
    clientX: number;
    clientY: number;
    iframeLeft: number;
    iframeWidth: number;
    eventClientX: number;
    target?: string;
  }) => void;
  processIframeClick: (data: {
    type: 'iframe-click';
    clientX: number;
    clientY: number;
    iframeLeft: number;
    iframeWidth: number;
    eventClientX: number;
    target?: string;
  }) => void;
  handleSelectionEnd: (doc: Document) => void;
  handleSelectionChange: (doc: Document) => void;
  handleTouchEnd: (event: TouchEvent, doc: Document) => void;
  handleTouchMove: (event: TouchEvent, doc: Document) => void;
  injectMobileSelectionStyles: (doc: Document) => void;
}

describe('ReaderEventService', () => {
  const getAllAnnotations = vi.fn(() => [] as {value: string}[]);
  const getAnnotationStyle = vi.fn();
  const getOverlayerDrawFunction = vi.fn(() => vi.fn(() => document.createElementNS('http://www.w3.org/2000/svg', 'path')));
  const prev = vi.fn();
  const next = vi.fn();
  const getCFI = vi.fn();
  const getContents = vi.fn();
  let tapToTurnEnabled = true;
  let flow: 'paginated' | 'scrolled' = 'paginated';
  const isTapToTurnEnabled = vi.fn(() => tapToTurnForState({tapToTurnPage: tapToTurnEnabled, flow}));
  let selectionEnabled = true;
  const isSelectionEnabled = vi.fn(() => selectionEnabled);
  let swipeNavigationEnabled = false;
  const isSwipeNavigationEnabled = vi.fn(() => swipeNavigationEnabled);
  const clearWordPreview = vi.fn();
  let wordTapHandled = false;
  const onWordTap = vi.fn(() => wordTapHandled);
  let wordSelectionHandled = false;
  const onWordSelection = vi.fn(() => wordSelectionHandled);
  const onWordHover = vi.fn();
  const postMessageSpy = vi.spyOn(window, 'postMessage').mockImplementation(() => undefined);

  let service: ReaderEventService;
  let privateService: PrivateReaderEventService;
  let view: TestView;
  let emittedEvents: ViewEvent[];
  let defaultSelection: TestSelection;
  let defaultView: {
    frameElement: HTMLIFrameElement;
    getSelection: () => TestSelection;
  };
  let doc: Document;
  let iframe: HTMLIFrameElement;

  function createView(width = 600): TestView {
    const element = document.createElement('div') as TestView;
    element.isFixedLayout = true;
    element.addAnnotationSpy = vi.fn();
    element.addAnnotation = annotation => {
      element.addAnnotationSpy(annotation);
    };
    Object.defineProperty(element, 'getBoundingClientRect', {
      value: () => new DOMRect(20, 10, width, 400),
    });
    return element;
  }

  function installSelection(targetDoc: Document, selection: TestSelection): void {
    const currentDefaultView = targetDoc.defaultView;
    if (!currentDefaultView) {
      throw new Error('expected defaultView');
    }
    Object.defineProperty(currentDefaultView, 'getSelection', {
      value: () => selection,
      configurable: true,
    });
  }

  function createTouchEvent(
    type: string,
    changed: {clientX: number; clientY: number}[],
    active: {clientX: number; clientY: number}[] = changed,
  ): TouchEvent {
    const event = new Event(type, {bubbles: true, cancelable: true}) as TouchEvent;
    Object.defineProperty(event, 'changedTouches', {value: changed, configurable: true});
    Object.defineProperty(event, 'touches', {value: active, configurable: true});
    return event;
  }

  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-03-27T03:30:00Z'));
    Reflect.deleteProperty(window, 'ontouchstart');
    Object.defineProperty(navigator, 'maxTouchPoints', {
      value: 0,
      configurable: true,
    });

    getAllAnnotations.mockReset();
    getAllAnnotations.mockReturnValue([]);
    getAnnotationStyle.mockReset();
    getOverlayerDrawFunction.mockReset();
    getOverlayerDrawFunction.mockReturnValue(vi.fn(() => document.createElementNS('http://www.w3.org/2000/svg', 'path')));
    prev.mockReset();
    next.mockReset();
    getCFI.mockReset();
    getContents.mockReset();
    tapToTurnEnabled = true;
    flow = 'paginated';
    isTapToTurnEnabled.mockClear();
    selectionEnabled = true;
    isSelectionEnabled.mockClear();
    swipeNavigationEnabled = false;
    isSwipeNavigationEnabled.mockClear();
    clearWordPreview.mockClear();
    wordTapHandled = false;
    onWordTap.mockClear();
    wordSelectionHandled = false;
    onWordSelection.mockClear();
    onWordHover.mockClear();
    postMessageSpy.mockClear();

    Object.defineProperty(window, 'matchMedia', {
      value: vi.fn(() => ({matches: true})),
      configurable: true,
    });

    doc = document.implementation.createHTMLDocument('reader-doc');
    iframe = doc.createElement('iframe');
    Object.defineProperty(iframe, 'getBoundingClientRect', {
      value: () => new DOMRect(120, 80, 500, 400),
    });

    defaultSelection = {
      isCollapsed: true,
      rangeCount: 0,
      getRangeAt: () => ({
        toString: () => '',
        getBoundingClientRect: () => new DOMRect(0, 0, 0, 0),
        commonAncestorContainer: doc.body,
        startContainer: doc.body,
        endContainer: doc.body,
        intersectsNode: () => false,
      }),
      anchorNode: null,
      focusNode: null,
    };
    defaultView = {
      frameElement: iframe,
      getSelection: () => defaultSelection,
    };
    Object.defineProperty(doc, 'defaultView', {
      value: defaultView,
      configurable: true,
    });
    installSelection(doc, defaultSelection);

    TestBed.configureTestingModule({
      providers: [
        {
          provide: ReaderAnnotationService,
          useValue: {
            getAllAnnotations,
            getAnnotationStyle,
            getOverlayerDrawFunction,
          },
        },
      ],
    });

    service = TestBed.inject(ReaderEventService);
    privateService = service as unknown as PrivateReaderEventService;
    view = createView();
    emittedEvents = [];
    service.events$.subscribe(event => emittedEvents.push(event));
    service.initialize(view, {
      prev,
      next,
      getCFI,
      getContents,
      isTapToTurnEnabled,
      isSelectionEnabled,
      isSwipeNavigationEnabled,
      clearWordPreview,
      onWordTap,
      onWordSelection,
      onWordHover,
    });
  });

  afterEach(() => {
    vi.useRealTimers();
    service.destroy();
    Reflect.deleteProperty(navigator, 'maxTouchPoints');
  });

  it('hydrates annotations on load and forwards load events', () => {
    getAllAnnotations.mockReturnValue([{value: 'cfi-1'}, {value: 'cfi-2'}]);

    view.dispatchEvent(new CustomEvent('load', {detail: {doc}}));
    vi.advanceTimersByTime(100);

    expect(view.addAnnotationSpy).toHaveBeenNthCalledWith(1, {value: 'cfi-1'});
    expect(view.addAnnotationSpy).toHaveBeenNthCalledWith(2, {value: 'cfi-2'});
    expect(emittedEvents).toContainEqual({type: 'load', detail: {doc}});
  });

  it('navigates and emits keyboard events for reader shortcuts while ignoring editable targets', () => {
    const input = document.createElement('input');
    input.dispatchEvent(new KeyboardEvent('keydown', {key: 'ArrowLeft', bubbles: true}));
    expect(prev).not.toHaveBeenCalled();

    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'ArrowLeft', bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'ArrowRight', bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: ' ', shiftKey: true, bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: ' ', bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Home', bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'End', bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'f', bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: 't', bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: 's', bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'n', bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: '?', bubbles: true}));
    document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}));

    expect(prev).toHaveBeenCalledTimes(2);
    expect(next).toHaveBeenCalledTimes(2);
    expect(emittedEvents.map(event => event.type)).toEqual(expect.arrayContaining([
      'go-first-section',
      'go-last-section',
      'toggle-fullscreen',
      'toggle-toc',
      'toggle-search',
      'toggle-notes',
      'toggle-shortcuts-help',
      'escape-pressed',
    ]));
  });

  it('handles iframe clicks with double-click suppression and middle tap fallback', () => {
    privateService.longHoldTimeout = setTimeout(() => undefined, 1_000);

    privateService.handleIframeClickMessage({
      type: 'iframe-click',
      clientX: 40,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 20,
    });
    vi.advanceTimersByTime(300);
    expect(prev).toHaveBeenCalledTimes(1);

    vi.setSystemTime(new Date('2026-03-27T03:30:01Z'));
    privateService.handleIframeClickMessage({
      type: 'iframe-click',
      clientX: 280,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 260,
    });
    vi.setSystemTime(new Date('2026-03-27T03:30:01.100Z'));
    privateService.handleIframeClickMessage({
      type: 'iframe-click',
      clientX: 285,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 265,
    });
    vi.advanceTimersByTime(300);

    expect(emittedEvents.filter(event => event.type === 'middle-single-tap')).toHaveLength(1);

    vi.setSystemTime(new Date('2026-03-27T03:30:02Z'));
    privateService.handleIframeClickMessage({
      type: 'iframe-click',
      clientX: 300,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 280,
      target: 'SPAN',
    });
    vi.advanceTimersByTime(300);

    expect(emittedEvents.filter(event => event.type === 'middle-single-tap')).toHaveLength(2);
    expect(emittedEvents.at(-1)?.type).toBe('middle-single-tap');
  });

  it('highlights a translated word in a page-turn zone without starting new translations there', () => {
    getContents.mockReturnValue([{index: 7, doc}]);
    tapToTurnEnabled = true;
    wordTapHandled = true;
    view.dispatchEvent(new CustomEvent('load', {detail: {doc}}));

    doc.body.dispatchEvent(new MouseEvent('click', {bubbles: true, clientX: 30, clientY: 40}));

    expect(onWordTap).toHaveBeenCalledWith(doc, 30, 40, 7, false);
    expect(clearWordPreview).not.toHaveBeenCalled();
    expect(postMessageSpy).not.toHaveBeenCalled();
  });

  it('turns the page on a click outside translated words while tap-to-turn is enabled', () => {
    getContents.mockReturnValue([{index: 7, doc}]);
    tapToTurnEnabled = true;
    wordTapHandled = false;
    view.dispatchEvent(new CustomEvent('load', {detail: {doc}}));

    doc.body.dispatchEvent(new MouseEvent('click', {bubbles: true, clientX: 30, clientY: 40}));

    expect(onWordTap).toHaveBeenCalledWith(doc, 30, 40, 7, false);
    expect(clearWordPreview).toHaveBeenCalled();
    expect(postMessageSpy).toHaveBeenCalledWith(expect.objectContaining({type: 'iframe-click'}), '*');
  });

  it('highlights a translated word on a click when tap-to-turn is disabled', () => {
    getContents.mockReturnValue([{index: 7, doc}]);
    tapToTurnEnabled = false;
    wordTapHandled = true;
    view.dispatchEvent(new CustomEvent('load', {detail: {doc}}));

    doc.body.dispatchEvent(new MouseEvent('click', {bubbles: true, clientX: 30, clientY: 40}));

    expect(onWordTap).toHaveBeenCalledWith(doc, 30, 40, 7, true);
    expect(clearWordPreview).not.toHaveBeenCalled();
    expect(postMessageSpy).not.toHaveBeenCalled();
  });

  it('lets clicks fall through when tap-to-turn is disabled and no word is handled', () => {
    getContents.mockReturnValue([{index: 7, doc}]);
    tapToTurnEnabled = false;
    view.dispatchEvent(new CustomEvent('load', {detail: {doc}}));

    doc.body.dispatchEvent(new MouseEvent('click', {bubbles: true, clientX: 30, clientY: 40}));

    expect(onWordTap).toHaveBeenCalledWith(doc, 30, 40, 7, true);
    expect(postMessageSpy).toHaveBeenCalledWith(expect.objectContaining({type: 'iframe-click'}), '*');
  });

  it('allows starting a translation from the middle zone while tap-to-turn is enabled', () => {
    getContents.mockReturnValue([{index: 7, doc}]);
    tapToTurnEnabled = true;
    view.dispatchEvent(new CustomEvent('load', {detail: {doc}}));

    // iframe starts at x=120 and the view at x=20 with width 600, so x=300 is the middle zone.
    doc.body.dispatchEvent(new MouseEvent('click', {bubbles: true, clientX: 200, clientY: 40}));

    expect(onWordTap).toHaveBeenCalledWith(doc, 200, 40, 7, true);
  });

  it('marks a right-zone touch tap as navigation while tap-to-turn is enabled', () => {
    getContents.mockReturnValue([{index: 5, doc}]);
    tapToTurnEnabled = true;
    privateService.touchStartX = 400;
    privateService.touchStartY = 90;
    privateService.touchStartTime = Date.now() - 100;

    privateService.handleTouchEnd(createTouchEvent('touchend', [{clientX: 400, clientY: 92}]), doc);

    expect(onWordTap).toHaveBeenCalledWith(doc, 400, 92, 5, false);
    expect(postMessageSpy).toHaveBeenCalledWith(expect.objectContaining({type: 'iframe-click'}), '*');
  });

  it('highlights a short touch tap on a translated word', () => {
    getContents.mockReturnValue([{index: 5, doc}]);
    tapToTurnEnabled = true;
    wordTapHandled = true;
    privateService.touchStartX = 120;
    privateService.touchStartY = 90;
    privateService.touchStartTime = Date.now() - 100;

    const tap = createTouchEvent('touchend', [{clientX: 122, clientY: 92}]);
    privateService.handleTouchEnd(tap, doc);

    expect(onWordTap).toHaveBeenCalledWith(doc, 122, 92, 5, true);
    expect(postMessageSpy).not.toHaveBeenCalled();
  });

  it('highlights word pairs from a selection before the selection popup is gated', () => {
    selectionEnabled = false;
    getContents.mockReturnValue([{index: 7, doc}]);
    wordSelectionHandled = true;
    const selectedRange = {
      toString: () => 'Hello brave',
      getBoundingClientRect: () => new DOMRect(10, 10, 80, 20),
      commonAncestorContainer: doc.body,
      startContainer: doc.body,
      endContainer: doc.body,
      intersectsNode: () => false,
    };
    installSelection(doc, {
      isCollapsed: false,
      rangeCount: 1,
      getRangeAt: () => selectedRange,
      anchorNode: doc.body,
      focusNode: doc.body,
    });

    privateService.handleSelectionEnd(doc);
    vi.advanceTimersByTime(10);

    expect(onWordSelection).toHaveBeenCalledWith(doc, selectedRange, 7);
    expect(emittedEvents.filter(event => event.type === 'text-selected')).toHaveLength(0);
  });

  it('coalesces pointer hover to one call per frame with the latest position', () => {
    const frames: FrameRequestCallback[] = [];
    const raf = vi.spyOn(window, 'requestAnimationFrame').mockImplementation(callback => {
      frames.push(callback);
      return frames.length;
    });
    getContents.mockReturnValue([{index: 3, doc}]);
    view.dispatchEvent(new CustomEvent('load', {detail: {doc}}));

    doc.body.dispatchEvent(new MouseEvent('mousemove', {bubbles: true, clientX: 10, clientY: 20}));
    doc.body.dispatchEvent(new MouseEvent('mousemove', {bubbles: true, clientX: 12, clientY: 22}));
    expect(onWordHover).not.toHaveBeenCalled();
    expect(frames).toHaveLength(1);

    frames.shift()!(0);
    expect(onWordHover).toHaveBeenCalledTimes(1);
    expect(onWordHover).toHaveBeenLastCalledWith(doc, 12, 22, 3);

    doc.body.dispatchEvent(new MouseEvent('mousemove', {bubbles: true, clientX: 14, clientY: 24}));
    frames.shift()!(16);
    expect(onWordHover).toHaveBeenCalledTimes(2);
    expect(onWordHover).toHaveBeenLastCalledWith(doc, 14, 24, 3);
    raf.mockRestore();
  });

  it('skips the hover frame while text is selected', () => {
    const frames: FrameRequestCallback[] = [];
    const raf = vi.spyOn(window, 'requestAnimationFrame').mockImplementation(callback => {
      frames.push(callback);
      return frames.length;
    });
    getContents.mockReturnValue([{index: 3, doc}]);
    view.dispatchEvent(new CustomEvent('load', {detail: {doc}}));

    doc.body.dispatchEvent(new MouseEvent('mousemove', {bubbles: true, clientX: 10, clientY: 20}));
    installSelection(doc, {...defaultSelection, isCollapsed: false, rangeCount: 1});
    frames.shift()!(0);

    expect(onWordHover).not.toHaveBeenCalled();
    raf.mockRestore();
  });

  it('clears only the preview when a wheel scroll starts', () => {
    view.dispatchEvent(new CustomEvent('load', {detail: {doc}}));

    doc.body.dispatchEvent(new WheelEvent('wheel', {bubbles: true, deltaY: 80}));

    expect(clearWordPreview).toHaveBeenCalled();
  });

  it('clears only the preview when a touch scroll starts', () => {
    view.dispatchEvent(new CustomEvent('load', {detail: {doc}}));
    privateService.touchStartX = 100;
    privateService.touchStartY = 100;

    privateService.handleTouchMove(createTouchEvent('touchmove', [{clientX: 102, clientY: 140}]), doc);

    expect(clearWordPreview).toHaveBeenCalled();
  });

  it('clears only the preview before publishing a relocate', () => {
    view.dispatchEvent(new CustomEvent('relocate', {detail: {cfi: 'epubcfi(/6/2!/4/2:0)'}}));

    expect(clearWordPreview).toHaveBeenCalledTimes(1);
    expect(emittedEvents.at(-1)?.type).toBe('relocate');
  });

  it('clears only the preview when the text selection collapses', () => {
    privateService.handleSelectionChange(doc);
    vi.advanceTimersByTime(300);

    expect(clearWordPreview).toHaveBeenCalled();
    expect(emittedEvents.at(-1)?.type).toBe('text-deselected');
  });

  it('turns pages via side-zone taps on touch devices when tap-to-turn is enabled', () => {
    Object.defineProperty(navigator, 'maxTouchPoints', {value: 5, configurable: true});
    tapToTurnEnabled = true;

    privateService.longHoldTimeout = setTimeout(() => undefined, 1_000);
    privateService.processIframeClick({
      type: 'iframe-click',
      clientX: 40,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 20,
    });
    expect(prev).toHaveBeenCalledTimes(1);
    expect(next).not.toHaveBeenCalled();

    privateService.isNavigating = false;
    privateService.longHoldTimeout = setTimeout(() => undefined, 1_000);
    privateService.processIframeClick({
      type: 'iframe-click',
      clientX: 560,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 540,
    });
    expect(next).toHaveBeenCalledTimes(1);
    expect(emittedEvents.filter(event => event.type === 'middle-single-tap')).toHaveLength(0);
  });

  it('does not turn pages on edge taps while the reader is scrolled', () => {
    tapToTurnEnabled = true;
    flow = 'scrolled';
    privateService.longHoldTimeout = setTimeout(() => undefined, 1_000);

    privateService.processIframeClick({
      type: 'iframe-click',
      clientX: 40,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 20,
    });
    privateService.processIframeClick({
      type: 'iframe-click',
      clientX: 560,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 540,
    });

    expect(prev).not.toHaveBeenCalled();
    expect(next).not.toHaveBeenCalled();
    expect(emittedEvents.filter(event => event.type === 'middle-single-tap')).toHaveLength(2);

    flow = 'paginated';
    privateService.longHoldTimeout = setTimeout(() => undefined, 1_000);
    privateService.processIframeClick({
      type: 'iframe-click',
      clientX: 40,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 20,
    });

    expect(prev).toHaveBeenCalledTimes(1);
  });

  it('toggles bars instead of turning pages when tap-to-turn is disabled', () => {
    tapToTurnEnabled = false;

    privateService.longHoldTimeout = setTimeout(() => undefined, 1_000);
    privateService.processIframeClick({
      type: 'iframe-click',
      clientX: 40,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 20,
    });
    privateService.processIframeClick({
      type: 'iframe-click',
      clientX: 560,
      clientY: 100,
      iframeLeft: 0,
      iframeWidth: 600,
      eventClientX: 540,
    });

    expect(prev).not.toHaveBeenCalled();
    expect(next).not.toHaveBeenCalled();
    expect(emittedEvents.filter(event => event.type === 'middle-single-tap')).toHaveLength(2);
  });

  it('processes touch gestures for swipe navigation, short taps, and selected text', () => {
    privateService.longHoldTimeout = setTimeout(() => undefined, 1_000);
    privateService.touchStartX = 150;
    privateService.touchStartY = 120;
    privateService.touchStartTime = Date.now() - 100;

    const swipeLeft = createTouchEvent('touchend', [{clientX: 60, clientY: 120}]);
    privateService.handleTouchEnd(swipeLeft, doc);
    expect(next).toHaveBeenCalledTimes(1);

    privateService.isNavigating = false;
    privateService.touchStartX = 120;
    privateService.touchStartY = 90;
    privateService.touchStartTime = Date.now() - 100;

    const tap = createTouchEvent('touchend', [{clientX: 122, clientY: 92}]);
    privateService.handleTouchEnd(tap, doc);
    expect(postMessageSpy).toHaveBeenCalledWith(expect.objectContaining({
      type: 'iframe-click',
      target: undefined,
    }), '*');

    const selectedRange: RangeLike = {
      toString: () => 'Highlighted text',
      getBoundingClientRect: () => new DOMRect(20, 15, 80, 20),
      commonAncestorContainer: doc.body,
      startContainer: doc.body,
      endContainer: doc.body,
      intersectsNode: () => false,
    };
    installSelection(doc, {
      isCollapsed: false,
      rangeCount: 1,
      getRangeAt: () => selectedRange,
      anchorNode: doc.body,
      focusNode: doc.body,
    });
    getContents.mockReturnValue([{index: 7, doc}]);
    getCFI.mockReturnValue('epubcfi(/6/2!/4/2:0)');

    const selectedTouch = createTouchEvent('touchend', [{clientX: 140, clientY: 120}]);
    privateService.handleTouchEnd(selectedTouch, doc);
    vi.advanceTimersByTime(50);
    vi.advanceTimersByTime(10);

    expect(emittedEvents.at(-1)).toMatchObject({
      type: 'text-selected',
      detail: {
        text: 'Highlighted text',
        cfi: 'epubcfi(/6/2!/4/2:0)',
        index: 7,
      },
    });
  });

  it('turns pages on a horizontal swipe in the scrolled flow', () => {
    view.isFixedLayout = false;
    swipeNavigationEnabled = true;
    privateService.touchStartX = 150;
    privateService.touchStartY = 120;
    privateService.touchStartTime = Date.now() - 100;

    privateService.handleTouchEnd(createTouchEvent('touchend', [{clientX: 60, clientY: 120}]), doc);

    expect(next).toHaveBeenCalledTimes(1);
  });

  it('ignores vertical swipes while swipe navigation is enabled', () => {
    view.isFixedLayout = false;
    swipeNavigationEnabled = true;
    privateService.touchStartX = 150;
    privateService.touchStartY = 220;
    privateService.touchStartTime = Date.now() - 100;

    privateService.handleTouchEnd(createTouchEvent('touchend', [{clientX: 40, clientY: 100}]), doc);

    expect(next).not.toHaveBeenCalled();
    expect(prev).not.toHaveBeenCalled();
  });

  it('keeps swipe navigation off outside scrolled or fixed-layout readers', () => {
    view.isFixedLayout = false;
    swipeNavigationEnabled = false;
    privateService.touchStartX = 150;
    privateService.touchStartY = 120;
    privateService.touchStartTime = Date.now() - 100;

    privateService.handleTouchEnd(createTouchEvent('touchend', [{clientX: 60, clientY: 120}]), doc);

    expect(next).not.toHaveBeenCalled();
  });

  it('debounces selection changes and only emits when selection text and CFI are available', () => {
    const emptyRange: RangeLike = {
      toString: () => '   ',
      getBoundingClientRect: () => new DOMRect(0, 0, 0, 0),
      commonAncestorContainer: doc.body,
      startContainer: doc.body,
      endContainer: doc.body,
      intersectsNode: () => false,
    };
    installSelection(doc, {
      isCollapsed: false,
      rangeCount: 1,
      getRangeAt: () => emptyRange,
      anchorNode: doc.body,
      focusNode: doc.body,
    });

    privateService.handleSelectionChange(doc);
    vi.advanceTimersByTime(300);
    expect(emittedEvents).toHaveLength(0);

    const visibleRange: RangeLike = {
      toString: () => 'Visible note',
      getBoundingClientRect: () => new DOMRect(10, 10, 60, 25),
      commonAncestorContainer: doc.body,
      startContainer: doc.body,
      endContainer: doc.body,
      intersectsNode: () => false,
    };
    installSelection(doc, {
      isCollapsed: false,
      rangeCount: 1,
      getRangeAt: () => visibleRange,
      anchorNode: doc.body,
      focusNode: doc.body,
    });
    getContents.mockReturnValue([{index: 3, doc}]);
    getCFI.mockReturnValueOnce(null).mockReturnValueOnce('epubcfi(/6/8!/4/2:0)');

    privateService.handleSelectionEnd(doc);
    vi.advanceTimersByTime(10);
    expect(emittedEvents).toHaveLength(0);

    privateService.handleSelectionEnd(doc);
    vi.advanceTimersByTime(10);
    expect(emittedEvents.at(-1)).toMatchObject({
      type: 'text-selected',
      detail: {
        text: 'Visible note',
        cfi: 'epubcfi(/6/8!/4/2:0)',
        index: 3,
      },
      popupPosition: {
        showBelow: true,
      },
    });
  });

  it('suppresses the selection popup when selection popups are disabled', () => {
    selectionEnabled = false;
    Object.defineProperty(navigator, 'maxTouchPoints', {value: 5, configurable: true});

    const selectedRange: RangeLike = {
      toString: () => 'Highlighted text',
      getBoundingClientRect: () => new DOMRect(20, 15, 80, 20),
      commonAncestorContainer: doc.body,
      startContainer: doc.body,
      endContainer: doc.body,
      intersectsNode: () => false,
    };
    installSelection(doc, {
      isCollapsed: false,
      rangeCount: 1,
      getRangeAt: () => selectedRange,
      anchorNode: doc.body,
      focusNode: doc.body,
    });
    getContents.mockReturnValue([{index: 7, doc}]);
    getCFI.mockReturnValue('epubcfi(/6/2!/4/2:0)');

    privateService.handleSelectionEnd(doc);
    vi.advanceTimersByTime(20);

    expect(emittedEvents.filter(event => event.type === 'text-selected')).toHaveLength(0);
  });

  it('keeps native text selection and the system callout when selection popups are disabled', () => {
    selectionEnabled = false;
    Object.defineProperty(navigator, 'maxTouchPoints', {value: 5, configurable: true});
    const styleDoc = document.implementation.createHTMLDocument('touch-disabled');

    privateService.injectMobileSelectionStyles(styleDoc);

    const style = styleDoc.getElementById('grimmory-mobile-selection-styles');
    expect(style?.textContent).toContain('user-select: text');
    expect(style?.textContent).toContain('-webkit-touch-callout: default');
  });

  it('keeps text selection available on desktop when selection popups are disabled', () => {
    selectionEnabled = false;
    Object.defineProperty(navigator, 'maxTouchPoints', {value: 0, configurable: true});
    const styleDoc = document.implementation.createHTMLDocument('desktop-disabled');

    privateService.injectMobileSelectionStyles(styleDoc);

    const style = styleDoc.getElementById('grimmory-mobile-selection-styles');
    expect(style?.textContent).toContain('user-select: text');
    expect(style?.textContent).toContain('-webkit-touch-callout: default');
  });

  it('suppresses the system callout while keeping selection when popups are enabled', () => {
    selectionEnabled = true;
    Object.defineProperty(navigator, 'maxTouchPoints', {value: 5, configurable: true});
    const styleDoc = document.implementation.createHTMLDocument('touch-enabled');

    privateService.injectMobileSelectionStyles(styleDoc);

    const style = styleDoc.getElementById('grimmory-mobile-selection-styles');
    expect(style?.textContent).toContain('user-select: text');
    expect(style?.textContent).toContain('-webkit-touch-callout: none');
  });

  it('styles draw-annotation events when a stored annotation style exists', () => {
    const draw = vi.fn();
    const overlayer = vi.fn(() => document.createElementNS('http://www.w3.org/2000/svg', 'rect'));

    getAnnotationStyle.mockReturnValue({color: '#0f0', style: 'highlight'});
    getOverlayerDrawFunction.mockReturnValue(overlayer);

    view.dispatchEvent(new CustomEvent('draw-annotation', {
      detail: {
        draw,
        annotation: {value: 'epubcfi(/6/2!/4/2:0)'},
        doc,
        range: document.createRange(),
      },
    }));

    expect(getAnnotationStyle).toHaveBeenCalledWith('epubcfi(/6/2!/4/2:0)');
    expect(draw).toHaveBeenCalledWith(overlayer, {color: '#0f0'});
    expect(emittedEvents.at(-1)?.type).toBe('draw-annotation');
  });
});
