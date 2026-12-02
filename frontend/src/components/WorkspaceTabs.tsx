import { useEffect, useRef, useState } from 'react';

interface WorkspaceTab {
  id: string;
  href: string;
  label: string;
}

export function WorkspaceTabs({ active, onNavigate }: {
  active: WorkspaceTab | null;
  onNavigate: (href: string) => Promise<boolean | undefined>;
}) {
  const [opened, setOpened] = useState<WorkspaceTab[]>(() => active ? [active] : []);
  const list = useRef<HTMLOListElement>(null);
  const { id, href, label } = active ?? {};
  useEffect(() => {
    if (id === undefined || href === undefined || label === undefined) return;
    setOpened(tabs => tabs.some(tab => tab.id === id)
      ? tabs.map(tab => tab.id === id ? { id, href, label } : tab)
      : [...tabs, { id, href, label }]);
  }, [id, href, label]);
  useEffect(() => {
    const container = list.current;
    const selected = container?.querySelector('[data-active="true"]');
    if (!container || !selected) return;
    const bounds = container.getBoundingClientRect();
    const item = selected.getBoundingClientRect();
    if (item.right > bounds.right) container.scrollLeft += item.right - bounds.right;
    else if (item.left < bounds.left) container.scrollLeft -= bounds.left - item.left;
  }, [id, opened.length]);

  const close = async (tab: WorkspaceTab, index: number) => {
    if (tab.id === id) {
      const next = opened[index - 1] ?? opened[index + 1];
      if (!await onNavigate(next?.href ?? '/me/home')) return;
    } else {
      const focus = list.current?.querySelector<HTMLElement>('[aria-current="page"]') ?? document.getElementById('workspace-content');
      focus?.focus();
    }
    setOpened(tabs => tabs.filter(item => item.id !== tab.id));
  };

  if (opened.length === 0) return null;

  return <nav className="wl-workspace-tabs" aria-label="열린 업무 탭">
    <ol ref={list} className="wl-workspace-tabs-list">
      {opened.map((tab, index) => <li key={tab.id} data-active={tab.id === id}>
        <a href={tab.href} aria-label={tab.label + ' 탭'} aria-current={tab.id === id ? 'page' : undefined}>{tab.label}</a>
        <button type="button" aria-label={tab.label + ' 탭 닫기'} title={tab.label + ' 탭 닫기'}
          onClick={() => void close(tab, index)}>
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" aria-hidden="true">
            <path d="m6 6 12 12M18 6 6 18" />
          </svg>
        </button>
      </li>)}
    </ol>
  </nav>;
}
