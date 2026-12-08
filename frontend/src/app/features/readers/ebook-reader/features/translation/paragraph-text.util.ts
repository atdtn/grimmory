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
  if (!doc.body) {
    return [];
  }

  const paragraphs: ParagraphExtraction[] = [];
  for (const element of Array.from(doc.body.querySelectorAll<HTMLElement>(TRANSLATION_PARAGRAPH_SELECTOR))) {
    if (element.closest(`.${TRANSLATION_BLOCK_CLASS}`)) {
      continue;
    }
    if (element.querySelector(TRANSLATION_PARAGRAPH_SELECTOR)) {
      continue;
    }
    const extraction = extractParagraph(element);
    if (extraction && extraction.text.trim()) {
      paragraphs.push(extraction);
    }
  }
  return paragraphs;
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
