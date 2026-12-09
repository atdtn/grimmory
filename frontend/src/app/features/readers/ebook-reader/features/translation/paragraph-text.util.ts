export const TRANSLATION_BLOCK_CLASS = 'grimmory-translation';
export const TRANSLATION_HIDDEN_CLASS = 'grimmory-translations-hidden';
export const TRANSLATION_PARAGRAPH_SELECTOR = 'p, li, blockquote, h1, h2, h3, h4, h5, h6';

export interface TextChunk {
  node: Text | null;
  start: number;
  end: number;
  nodeStart: number;
}

export interface ParagraphExtraction {
  element: HTMLElement;
  text: string;
  chunks: TextChunk[];
  leadingTrim: number;
}

export function extractParagraphs(doc: Document): ParagraphExtraction[] {
  const paragraphs: ParagraphExtraction[] = [];
  for (const element of paragraphElements(doc)) {
    const extraction = extractParagraph(element);
    if (extraction && extraction.text.trim()) {
      paragraphs.push(extraction);
    }
  }
  return paragraphs;
}

/** Matches the backend limit on TranslationRequest.context. */
export const TRANSLATION_CONTEXT_MAX_CHARS = 2000;

/**
 * Text of the nearest non-empty paragraphs before and after `element`, trimmed to whole
 * words so the result stays within `maxChars`. DeepL reads it to resolve pronouns and terms.
 */
export function paragraphContext(element: HTMLElement, maxChars = TRANSLATION_CONTEXT_MAX_CHARS): string {
  const elements = paragraphElements(element.ownerDocument);
  const index = elements.indexOf(element);
  if (index < 0) {
    return '';
  }
  const budget = Math.floor((maxChars - 1) / 2);
  const before = tail(neighbourText(elements, index, -1), budget);
  const after = head(neighbourText(elements, index, 1), budget);
  return [before, after].filter(Boolean).join('\n');
}

function paragraphElements(doc: Document): HTMLElement[] {
  if (!doc.body) {
    return [];
  }
  return Array.from(doc.body.querySelectorAll<HTMLElement>(TRANSLATION_PARAGRAPH_SELECTOR)).filter(element =>
    !element.closest(`.${TRANSLATION_BLOCK_CLASS}`) && !element.querySelector(TRANSLATION_PARAGRAPH_SELECTOR)
  );
}

function neighbourText(elements: HTMLElement[], index: number, step: 1 | -1): string {
  for (let cursor = index + step; cursor >= 0 && cursor < elements.length; cursor += step) {
    const text = extractParagraph(elements[cursor])?.text ?? '';
    if (text) {
      return text;
    }
  }
  return '';
}

function head(text: string, maxChars: number): string {
  if (text.length <= maxChars) {
    return text;
  }
  const cut = text.slice(0, maxChars);
  if (/\s/.test(text[maxChars])) {
    return cut.trimEnd();
  }
  const lastSpace = cut.search(/\s\S*$/);
  return (lastSpace > 0 ? cut.slice(0, lastSpace) : cut).trimEnd();
}

function tail(text: string, maxChars: number): string {
  if (text.length <= maxChars) {
    return text;
  }
  const start = text.length - maxChars;
  const cut = text.slice(start);
  if (/\s/.test(text[start - 1])) {
    return cut.trimStart();
  }
  const firstSpace = cut.search(/\s/);
  return (firstSpace >= 0 && firstSpace < cut.length - 1 ? cut.slice(firstSpace) : cut).trimStart();
}

export function extractParagraph(element: HTMLElement): ParagraphExtraction | null {
  const doc = element.ownerDocument;
  const walker = doc.createTreeWalker(element, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT, {
    acceptNode: (node: Node) => {
      if (node.nodeType === Node.ELEMENT_NODE) {
        const el = node as HTMLElement;
        if (el.classList?.contains(TRANSLATION_BLOCK_CLASS) || ['SCRIPT', 'STYLE', 'NOSCRIPT'].includes(el.tagName)) {
          return NodeFilter.FILTER_REJECT;
        }
        return el.tagName === 'BR' ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_SKIP;
      }
      return NodeFilter.FILTER_ACCEPT;
    },
  });

  const chunks: TextChunk[] = [];
  let raw = '';
  let node: Node | null;
  while ((node = walker.nextNode())) {
    if (node.nodeType === Node.ELEMENT_NODE) {
      const anchor = chunks.length ? chunks[chunks.length - 1].node : null;
      chunks.push({node: anchor, start: raw.length, end: raw.length, nodeStart: 0});
      raw += '\n';
      continue;
    }

    const textNode = node as Text;
    if (!textNode.data) {
      continue;
    }
    chunks.push({node: textNode, start: raw.length, end: raw.length + textNode.data.length, nodeStart: 0});
    raw += textNode.data;
  }

  if (!raw) {
    return null;
  }

  const leadingTrim = raw.length - raw.trimStart().length;
  return {
    element,
    text: raw.trim(),
    chunks,
    leadingTrim,
  };
}

export function rangeForOffsets(extraction: ParagraphExtraction, start: number, end: number): Range | null {
  const doc = extraction.element.ownerDocument;
  if (start < 0 || end < start || end > extraction.text.length) {
    return null;
  }

  const rawStart = start + extraction.leadingTrim;
  const rawEnd = end + extraction.leadingTrim;
  const startPoint = pointForOffset(extraction.chunks, rawStart, false);
  const endPoint = pointForOffset(extraction.chunks, rawEnd, true);
  if (!startPoint || !endPoint) {
    return null;
  }

  const range = doc.createRange();
  range.setStart(startPoint.node, startPoint.offset);
  range.setEnd(endPoint.node, endPoint.offset);
  return range;
}

function pointForOffset(chunks: TextChunk[], offset: number, isEnd: boolean): { node: Text; offset: number } | null {
  const textChunks = chunks.filter(chunk => chunk.node !== null) as (TextChunk & { node: Text })[];
  if (textChunks.length === 0) {
    return null;
  }

  for (const chunk of textChunks) {
    if (offset >= chunk.start && offset <= chunk.end) {
      return {node: chunk.node, offset: Math.min(chunk.nodeStart + (offset - chunk.start), chunk.node.data.length)};
    }
  }

  const nearest = isEnd ? textChunks[textChunks.length - 1] : textChunks[0];
  return {
    node: nearest.node,
    offset: isEnd ? nearest.node.data.length : 0,
  };
}
