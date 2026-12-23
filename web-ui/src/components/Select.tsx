import React, { useCallback, useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from "react";
import { IconCheck, IconChevronDown } from "./Icons";

export interface SelectOption {
  value: string;
  label: string;
  disabled?: boolean;
  title?: string;
  /** Optional non-interactive group heading rendered before consecutive items sharing the same group. */
  group?: string;
}

export interface SelectProps {
  id?: string;
  value: string;
  onChange: (value: string) => void;
  options: SelectOption[];
  placeholder?: string;
  disabled?: boolean;
  className?: string;
  style?: React.CSSProperties;
  "aria-label"?: string;
  title?: string;
  size?: "sm" | "md";
}

function findNextEnabled(options: SelectOption[], start: number, step: 1 | -1): number {
  const len = options.length;
  if (len === 0) return -1;
  for (let i = 0; i < len; i++) {
    const idx = (start + step * i + len) % len;
    if (!options[idx].disabled) return idx;
  }
  return -1;
}

function findBoundaryEnabled(options: SelectOption[], fromStart: boolean): number {
  if (fromStart) {
    for (let i = 0; i < options.length; i++) if (!options[i].disabled) return i;
  } else {
    for (let i = options.length - 1; i >= 0; i--) if (!options[i].disabled) return i;
  }
  return -1;
}

export const Select: React.FC<SelectProps> = ({
  id,
  value,
  onChange,
  options,
  placeholder,
  disabled = false,
  className,
  style,
  "aria-label": ariaLabel,
  title,
  size = "md",
}) => {
  const reactId = useId();
  const menuId = `igs-select-menu-${reactId.replace(/:/g, "")}`;
  const triggerRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);

  const [open, setOpen] = useState(false);
  const [activeIndex, setActiveIndex] = useState(-1);
  const [menuStyle, setMenuStyle] = useState<React.CSSProperties>({
    visibility: "hidden",
    left: 0,
    top: 0,
  });

  const selectedIndex = useMemo(() => options.findIndex((o) => o.value === value), [options, value]);
  const selectedOption = selectedIndex >= 0 ? options[selectedIndex] : undefined;
  const displayLabel = selectedOption ? selectedOption.label : placeholder ?? value ?? "";

  const closeMenu = useCallback((returnFocus = false) => {
    setOpen(false);
    if (returnFocus) {
      triggerRef.current?.focus({ preventScroll: true });
    }
  }, []);

  const openMenu = useCallback(
    (preferIndex?: number) => {
      if (disabled || options.length === 0) return;
      let nextIdx = preferIndex ?? selectedIndex;
      if (nextIdx < 0 || nextIdx >= options.length || options[nextIdx].disabled) {
        nextIdx = findBoundaryEnabled(options, true);
      }
      setActiveIndex(nextIdx);
      setMenuStyle({ visibility: "hidden", left: 0, top: 0 });
      setOpen(true);
    },
    [disabled, options, selectedIndex]
  );

  const selectIndex = useCallback(
    (idx: number) => {
      const opt = options[idx];
      if (!opt || opt.disabled) return;
      if (opt.value !== value) onChange(opt.value);
      closeMenu(true);
    },
    [options, value, onChange, closeMenu]
  );

  // Close if disabled or options emptied while open.
  useEffect(() => {
    if (open && (disabled || options.length === 0)) setOpen(false);
  }, [open, disabled, options.length]);

  // Position the floating listbox relative to the trigger, flipping upward near viewport bottom.
  const positionMenu = useCallback(() => {
    const trigger = triggerRef.current;
    const menu = menuRef.current;
    if (!trigger || !menu) return;

    const margin = 8;
    const gap = 4;
    const tRect = trigger.getBoundingClientRect();
    const minW = Math.ceil(tRect.width);
    const maxW = Math.min(420, window.innerWidth - margin * 2);

    const spaceBelow = window.innerHeight - tRect.bottom - margin - gap;
    const spaceAbove = tRect.top - margin - gap;
    const flipUp = spaceBelow < 180 && spaceAbove > spaceBelow;
    const availableH = Math.max(96, Math.min(280, flipUp ? spaceAbove : spaceBelow));

    // Measure natural menu dimensions at target width constraints.
    menu.style.minWidth = `${minW}px`;
    menu.style.maxWidth = `${maxW}px`;
    menu.style.maxHeight = `${availableH}px`;
    menu.style.left = "0px";
    menu.style.top = "0px";

    const mRect = menu.getBoundingClientRect();
    const measuredW = mRect.width;
    const measuredH = Math.min(mRect.height, availableH);

    let left = tRect.left;
    if (left + measuredW > window.innerWidth - margin) {
      left = Math.max(margin, window.innerWidth - measuredW - margin);
    }
    if (left < margin) left = margin;

    let top = flipUp ? tRect.top - measuredH - gap : tRect.bottom + gap;
    if (top + measuredH > window.innerHeight - margin) {
      top = Math.max(margin, window.innerHeight - measuredH - margin);
    }
    if (top < margin) top = margin;

    // Compensate if any ancestor (e.g. modal backdrop-filter) shifts the position: fixed containing block.
    const originRect = menu.getBoundingClientRect();
    const adjLeft = left - originRect.left;
    const adjTop = top - originRect.top;

    setMenuStyle({
      visibility: "visible",
      left: adjLeft,
      top: adjTop,
      minWidth: minW,
      maxWidth: maxW,
      maxHeight: availableH,
    });
  }, []);

  useLayoutEffect(() => {
    if (!open) return;
    positionMenu();
    const activeEl = menuRef.current?.querySelector<HTMLElement>(`[data-opt-idx="${activeIndex}"]`);
    activeEl?.scrollIntoView({ block: "nearest" });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, positionMenu]);

  // Keep active item visible when navigating by keyboard.
  useEffect(() => {
    if (!open || activeIndex < 0) return;
    const activeEl = menuRef.current?.querySelector<HTMLElement>(`[data-opt-idx="${activeIndex}"]`);
    activeEl?.scrollIntoView({ block: "nearest" });
  }, [open, activeIndex]);

  // Global outside-click, Escape/keyboard (capture so parent modals don't close on Escape), scroll, resize.
  useEffect(() => {
    if (!open) return;

    const onDown = (e: MouseEvent) => {
      const target = e.target as Node;
      if (triggerRef.current?.contains(target) || menuRef.current?.contains(target)) return;
      closeMenu(false);
    };

    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        closeMenu(true);
        return;
      }
      if (e.key === "ArrowDown") {
        e.preventDefault();
        e.stopPropagation();
        setActiveIndex((prev) => findNextEnabled(options, prev + 1, 1));
        return;
      }
      if (e.key === "ArrowUp") {
        e.preventDefault();
        e.stopPropagation();
        setActiveIndex((prev) => findNextEnabled(options, prev - 1, -1));
        return;
      }
      if (e.key === "Home") {
        e.preventDefault();
        e.stopPropagation();
        setActiveIndex(findBoundaryEnabled(options, true));
        return;
      }
      if (e.key === "End") {
        e.preventDefault();
        e.stopPropagation();
        setActiveIndex(findBoundaryEnabled(options, false));
        return;
      }
      if (e.key === "Enter" || e.key === " ") {
        e.preventDefault();
        e.stopPropagation();
        if (activeIndex >= 0) selectIndex(activeIndex);
        else closeMenu(true);
        return;
      }
      if (e.key === "Tab") {
        closeMenu(false);
      }
    };

    const onScroll = (e: Event) => {
      if (menuRef.current && e.target instanceof Node && menuRef.current.contains(e.target)) return;
      closeMenu(false);
    };

    const onResize = () => closeMenu(false);
    const onBlur = () => closeMenu(false);

    window.addEventListener("mousedown", onDown, true);
    window.addEventListener("keydown", onKey, true);
    window.addEventListener("resize", onResize);
    window.addEventListener("blur", onBlur);
    document.addEventListener("scroll", onScroll, true);
    return () => {
      window.removeEventListener("mousedown", onDown, true);
      window.removeEventListener("keydown", onKey, true);
      window.removeEventListener("resize", onResize);
      window.removeEventListener("blur", onBlur);
      document.removeEventListener("scroll", onScroll, true);
    };
  }, [open, options, activeIndex, closeMenu, selectIndex]);

  const onTriggerKeyDown = (e: React.KeyboardEvent<HTMLButtonElement>) => {
    if (disabled || open) return;
    if (e.key === "ArrowDown") {
      e.preventDefault();
      openMenu(selectedIndex >= 0 ? findNextEnabled(options, selectedIndex + 1, 1) : findBoundaryEnabled(options, true));
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      openMenu(selectedIndex >= 0 ? findNextEnabled(options, selectedIndex - 1, -1) : findBoundaryEnabled(options, false));
    } else if (e.key === "Home") {
      e.preventDefault();
      openMenu(findBoundaryEnabled(options, true));
    } else if (e.key === "End") {
      e.preventDefault();
      openMenu(findBoundaryEnabled(options, false));
    } else if (e.key === "Enter" || e.key === " ") {
      e.preventDefault();
      openMenu();
    }
  };

  const triggerClasses = [
    "igs-select-trigger",
    size === "sm" ? "igs-select-sm" : "",
    open ? "is-open" : "",
    className || "",
  ]
    .filter(Boolean)
    .join(" ");

  const activeOptId = open && activeIndex >= 0 ? `${menuId}-opt-${activeIndex}` : undefined;

  return (
    <>
      <button
        ref={triggerRef}
        id={id}
        type="button"
        role="combobox"
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? menuId : undefined}
        aria-activedescendant={activeOptId}
        aria-label={ariaLabel}
        title={title ?? selectedOption?.title ?? displayLabel}
        disabled={disabled}
        className={triggerClasses}
        style={style}
        onClick={() => (open ? closeMenu(true) : openMenu())}
        onKeyDown={onTriggerKeyDown}
      >
        <span className="igs-select-value igs-truncate">{displayLabel}</span>
        <IconChevronDown size={13} className="igs-select-chevron" aria-hidden="true" />
      </button>

      {open && (
        <div
          ref={menuRef}
          id={menuId}
          role="listbox"
          aria-label={ariaLabel}
          className="igs-select-menu"
          style={menuStyle}
        >
          {options.map((opt, idx) => {
            const prevGroup = idx > 0 ? options[idx - 1].group : undefined;
            const showGroup = opt.group && opt.group !== prevGroup;
            const isSelected = opt.value === value;
            const isActive = idx === activeIndex;
            const optCls = [
              "igs-select-option",
              isSelected ? "is-selected" : "",
              isActive ? "is-active" : "",
              opt.disabled ? "is-disabled" : "",
            ]
              .filter(Boolean)
              .join(" ");

            return (
              <React.Fragment key={`${opt.group || ""}:${opt.value}:${idx}`}>
                {showGroup && (
                  <div className="igs-select-group" role="presentation">
                    {opt.group}
                  </div>
                )}
                <button
                  id={`${menuId}-opt-${idx}`}
                  type="button"
                  role="option"
                  data-opt-idx={idx}
                  aria-selected={isSelected}
                  aria-disabled={opt.disabled || undefined}
                  disabled={opt.disabled}
                  title={opt.title ?? opt.label}
                  className={optCls}
                  onMouseEnter={() => {
                    if (!opt.disabled) setActiveIndex(idx);
                  }}
                  onMouseDown={(e) => e.preventDefault()}
                  onClick={() => selectIndex(idx)}
                >
                  <span className="igs-select-option-label igs-truncate">{opt.label}</span>
                  {isSelected && <IconCheck size={12} className="igs-select-option-check" aria-hidden="true" />}
                </button>
              </React.Fragment>
            );
          })}
        </div>
      )}
    </>
  );
};
