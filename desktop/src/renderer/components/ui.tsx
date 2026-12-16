import React, { useEffect, useRef, useState } from 'react';
import { IX } from './icons';

export function Card(props: { title?: React.ReactNode; icon?: React.ReactNode; actions?: React.ReactNode; className?: string; children: React.ReactNode; bodyClass?: string }) {
  return (
    <section className={`card ${props.className || ''}`}>
      {(props.title || props.actions) && (
        <header className="card-head">
          {props.icon && <span className="card-icon">{props.icon}</span>}
          <h2>{props.title}</h2>
          <div className="spacer" />
          {props.actions}
        </header>
      )}
      <div className={`card-body ${props.bodyClass || ''}`}>{props.children}</div>
    </section>
  );
}

export function Button(props: React.ButtonHTMLAttributes<HTMLButtonElement> & { kind?: 'primary' | 'success' | 'danger' | 'ghost' | 'default'; icon?: React.ReactNode; small?: boolean }) {
  const { kind = 'default', icon, small, className, children, ...rest } = props;
  return (
    <button type="button" className={`btn btn-${kind} ${small ? 'btn-sm' : ''} ${className || ''}`} {...rest}>
      {icon}
      {children && <span>{children}</span>}
    </button>
  );
}

export function IconButton(props: React.ButtonHTMLAttributes<HTMLButtonElement> & { label: string }) {
  const { label, children, className, ...rest } = props;
  return (
    <button type="button" className={`icon-btn ${className || ''}`} aria-label={label} title={label} {...rest}>
      {children}
    </button>
  );
}

export function Field(props: { label: string; hint?: string; error?: string | null; children: React.ReactNode; wide?: boolean }) {
  return (
    <label className={`field ${props.wide ? 'field-wide' : ''}`}>
      <span className="field-label">{props.label}</span>
      <span className="field-control">{props.children}</span>
      {props.error ? <span className="field-error">{props.error}</span> : props.hint ? <span className="field-hint">{props.hint}</span> : null}
    </label>
  );
}

/** Numeric text input that keeps the user's text while typing and reports parsed values. */
export function NumInput(props: {
  value: number | null | undefined;
  onChange: (v: number) => void;
  unit?: string;
  format?: (v: number | null | undefined) => string;
  parse?: (s: string) => number;
  integer?: boolean;
  allowEmpty?: boolean;
  onEmpty?: () => void;
  placeholder?: string;
  autoFocus?: boolean;
  ariaLabel?: string;
  disabled?: boolean;
}) {
  const fmt = props.format || ((v) => (v == null || !Number.isFinite(v) ? '' : String(v)));
  const [text, setText] = useState(fmt(props.value));
  const focused = useRef(false);
  useEffect(() => {
    if (!focused.current) setText(fmt(props.value));
  }, [props.value, props.format]);
  const invalid = text.trim() !== '' && !Number.isFinite((props.parse || Number)(text.replace(/,/g, '')));
  return (
    <span className={`num-input ${invalid ? 'invalid' : ''}`}>
      <input
        inputMode="decimal"
        value={text}
        placeholder={props.placeholder}
        autoFocus={props.autoFocus}
        aria-label={props.ariaLabel}
        aria-invalid={invalid}
        disabled={props.disabled}
        onFocus={(e) => { focused.current = true; e.target.select(); }}
        onBlur={() => { focused.current = false; setText(fmt(props.value)); }}
        onChange={(e) => {
          const t = e.target.value;
          setText(t);
          if (t.trim() === '') { if (props.onEmpty) props.onEmpty(); return; }
          const v = (props.parse || ((s: string) => Number(s.replace(/,/g, ''))))(t);
          if (Number.isFinite(v)) props.onChange(v);
        }}
      />
      {props.unit && <span className="unit">{props.unit}</span>}
    </span>
  );
}

export function Toggle(props: { checked: boolean; onChange: (v: boolean) => void; label?: string; disabled?: boolean }) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={props.checked}
      aria-label={props.label}
      disabled={props.disabled}
      className={`toggle ${props.checked ? 'on' : ''}`}
      onClick={() => props.onChange(!props.checked)}
    >
      <span className="knob" />
    </button>
  );
}

export function Modal(props: { title: string; onClose: () => void; children: React.ReactNode; footer?: React.ReactNode; wide?: boolean }) {
  useEffect(() => {
    const h = (e: KeyboardEvent) => { if (e.key === 'Escape') props.onClose(); };
    window.addEventListener('keydown', h);
    return () => window.removeEventListener('keydown', h);
  }, [props.onClose]);
  return (
    <div className="modal-backdrop" onMouseDown={(e) => { if (e.target === e.currentTarget) props.onClose(); }}>
      <div className={`modal ${props.wide ? 'modal-wide' : ''}`} role="dialog" aria-modal="true" aria-label={props.title}>
        <header className="modal-head">
          <h3>{props.title}</h3>
          <IconButton label="Close" onClick={props.onClose}><IX /></IconButton>
        </header>
        <div className="modal-body">{props.children}</div>
        {props.footer && <footer className="modal-foot">{props.footer}</footer>}
      </div>
    </div>
  );
}

export function Badge(props: { kind?: 'ok' | 'warn' | 'bad' | 'info' | 'muted'; children: React.ReactNode }) {
  return <span className={`badge badge-${props.kind || 'info'}`}>{props.children}</span>;
}

export function Empty(props: { title: string; children?: React.ReactNode; icon?: React.ReactNode }) {
  return (
    <div className="empty">
      {props.icon}
      <strong>{props.title}</strong>
      {props.children && <div className="empty-body">{props.children}</div>}
    </div>
  );
}

export function Stat(props: { label: string; value: React.ReactNode; icon?: React.ReactNode; strong?: boolean }) {
  return (
    <div className={`stat ${props.strong ? 'stat-strong' : ''}`}>
      {props.icon && <span className="stat-icon">{props.icon}</span>}
      <span className="stat-label">{props.label}</span>
      <span className="stat-value">{props.value}</span>
    </div>
  );
}

export function Progress(props: { value: number }) {
  return (
    <div className="progress" role="progressbar" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(props.value * 100)}>
      <div className="progress-bar" style={{ width: `${Math.min(100, Math.max(0, props.value * 100))}%` }} />
    </div>
  );
}
