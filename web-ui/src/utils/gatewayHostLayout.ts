/**
 * Adapts Ignition 8.3's Gateway page host (<main> flex column -> outlet -> .igs-root)
 * so Git Studio fills the exact remaining viewport without an outer native scrollbar,
 * bottom white strip, or Trial Mode banner overlap.
 *
 * Uses only structural DOM relationships (no Emotion hashed class names) and restores
 * every modified inline style property verbatim on cleanup / navigation away.
 */

interface SavedStyle {
  el: HTMLElement;
  prop: string;
  value: string;
  priority: string;
}

const SHORTHAND_LONGHANDS: Record<string, readonly string[]> = {
  overflow: ["overflow-x", "overflow-y"],
  flex: ["flex-grow", "flex-shrink", "flex-basis"],
};

function createStyleSaver() {
  const saved: SavedStyle[] = [];
  const seen = new Set<string>();
  const ids = new WeakMap<HTMLElement, number>();
  let nextId = 1;

  const elId = (el: HTMLElement): number => {
    let id = ids.get(el);
    if (!id) {
      id = nextId++;
      ids.set(el, id);
    }
    return id;
  };

  const capture = (el: HTMLElement, prop: string): void => {
    const key = `${elId(el)}:${prop}`;
    if (!seen.has(key)) {
      seen.add(key);
      saved.push({
        el,
        prop,
        value: el.style.getPropertyValue(prop),
        priority: el.style.getPropertyPriority(prop),
      });
    }
  };

  const set = (el: HTMLElement, prop: string, value: string, priority = ""): void => {
    const longhands = SHORTHAND_LONGHANDS[prop];
    if (longhands) {
      // Capture longhands before the shorthand so reverse-order restore clears/restores
      // the shorthand first, then re-applies any explicit longhand overrides verbatim.
      for (const lh of longhands) capture(el, lh);
    }
    capture(el, prop);
    el.style.setProperty(prop, value, priority);
  };

  const restore = (): void => {
    for (let i = saved.length - 1; i >= 0; i--) {
      const { el, prop, value, priority } = saved[i];
      if (value) {
        el.style.setProperty(prop, value, priority);
      } else {
        el.style.removeProperty(prop);
      }
    }
    saved.length = 0;
    seen.clear();
  };

  return { set, restore };
}

function isVisibleElement(el: HTMLElement): boolean {
  const cs = window.getComputedStyle(el);
  if (cs.display === "none" || cs.visibility === "hidden" || Number(cs.opacity) === 0) {
    return false;
  }
  const rect = el.getBoundingClientRect();
  return rect.width > 0 && rect.height > 0;
}

function measureBottomOverlap(root: HTMLElement, outlet: HTMLElement, main: HTMLElement): number {
  const rootRect = root.getBoundingClientRect();
  if (rootRect.height <= 0 || rootRect.width <= 0) return 0;

  let maxOverlap = 0;
  for (let i = 0; i < main.children.length; i++) {
    const child = main.children[i];
    if (child === outlet || !(child instanceof HTMLElement)) continue;
    if (!isVisibleElement(child)) continue;

    const childRect = child.getBoundingClientRect();
    const horizontalOverlap = childRect.right > rootRect.left && childRect.left < rootRect.right;
    if (!horizontalOverlap) continue;

    // Only consider bottom-anchored siblings (e.g. sticky/fixed Trial Mode or status banners).
    const isBottomBand = childRect.top >= rootRect.top + rootRect.height / 2;
    if (!isBottomBand) continue;

    const overlap = rootRect.bottom - childRect.top;
    if (overlap > 0.5) {
      maxOverlap = Math.max(maxOverlap, Math.ceil(overlap));
    }
  }
  return maxOverlap;
}

export function applyGatewayHostLayout(root: HTMLElement | null): () => void {
  if (!root || typeof window === "undefined") return () => {};

  const outlet = root.parentElement;
  const main = outlet?.parentElement;
  if (!outlet || !main || main.tagName !== "MAIN") return () => {};

  const mainStyle = window.getComputedStyle(main);
  if (!mainStyle.display.includes("flex") || mainStyle.flexDirection !== "column") {
    return () => {};
  }

  const saver = createStyleSaver();

  // Case A: allow outlet and .igs-root to shrink to the exact free space above flow/sticky banners.
  saver.set(outlet, "display", "flex");
  saver.set(outlet, "flex-direction", "column");
  saver.set(outlet, "flex", "1 1 0%");
  saver.set(outlet, "min-height", "0");
  saver.set(outlet, "overflow", "hidden");

  // Eliminate the outer native vertical scrollbar and sync <main> background with the active theme
  // so margins around/under the Trial Mode banner match the workbench chrome instead of white <body>.
  saver.set(main, "overflow", "hidden");
  const rootBg = window.getComputedStyle(root).backgroundColor;
  if (rootBg && rootBg !== "transparent" && rootBg !== "rgba(0, 0, 0, 0)") {
    saver.set(main, "background-color", rootBg);
  }

  // Case B: fallback padding if a banner sibling still geometrically overlaps .igs-root's bottom edge.
  let currentOverlap = "";
  const updateOverlap = (): void => {
    const px = measureBottomOverlap(root, outlet, main);
    const next = `${px}px`;
    if (next !== currentOverlap) {
      currentOverlap = next;
      saver.set(root, "--igs-host-overlap", next);
    }
  };

  let rafId = 0;
  let disposed = false;
  const scheduleMeasure = (): void => {
    if (disposed || rafId) return;
    rafId = window.requestAnimationFrame(() => {
      rafId = 0;
      if (!disposed) updateOverlap();
    });
  };

  const hasResizeObserver = typeof ResizeObserver !== "undefined";
  const resizeObserver = hasResizeObserver ? new ResizeObserver(scheduleMeasure) : null;
  const siblingObserver =
    typeof MutationObserver !== "undefined" ? new MutationObserver(scheduleMeasure) : null;
  const mainObserver =
    typeof MutationObserver !== "undefined"
      ? new MutationObserver(() => {
          syncObservedSiblings();
          scheduleMeasure();
        })
      : null;

  let observedSiblings = new Set<HTMLElement>();
  const syncObservedSiblings = (): void => {
    const nextSiblings = new Set<HTMLElement>();
    for (let i = 0; i < main.children.length; i++) {
      const child = main.children[i];
      if (child !== outlet && child instanceof HTMLElement) {
        nextSiblings.add(child);
      }
    }

    if (resizeObserver) {
      for (const el of observedSiblings) {
        if (!nextSiblings.has(el)) resizeObserver.unobserve(el);
      }
      for (const el of nextSiblings) {
        if (!observedSiblings.has(el)) resizeObserver.observe(el);
      }
    }

    if (siblingObserver) {
      siblingObserver.disconnect();
      for (const el of nextSiblings) {
        siblingObserver.observe(el, {
          childList: true,
          subtree: true,
          attributes: true,
          attributeFilter: ["class", "style", "hidden"],
        });
      }
    }

    observedSiblings = nextSiblings;
  };

  if (resizeObserver) {
    resizeObserver.observe(main);
    resizeObserver.observe(outlet);
  }
  syncObservedSiblings();
  if (mainObserver) {
    mainObserver.observe(main, { childList: true, subtree: false });
  }
  window.addEventListener("resize", scheduleMeasure);

  updateOverlap();

  return () => {
    disposed = true;
    if (rafId) window.cancelAnimationFrame(rafId);
    window.removeEventListener("resize", scheduleMeasure);
    mainObserver?.disconnect();
    siblingObserver?.disconnect();
    resizeObserver?.disconnect();
    saver.restore();
  };
}
