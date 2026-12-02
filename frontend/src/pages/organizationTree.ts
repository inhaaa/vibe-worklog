/** 조직 계층 시트의 정렬·연결선·표시 범위 계산. 화면과 분리해 단위 테스트한다. */
export interface TreeInput { key: string; parentKey: string | null; name: string; code: string; sortOrder: number; active: boolean }
export interface TreeLine<T> {
  item: T;
  depth: number;
  /** 조상 단계별 세로선 여부(깊이 1 조상부터). 그 조상 뒤에 형제가 남아 있으면 true. */
  guides: boolean[];
  last: boolean;
  hasChildren: boolean;
  /** 최상위부터 자신까지의 key */
  path: string[];
}
export interface VisibleOptions {
  collapsed: ReadonlySet<string>;
  query: string;
  includeInactive: boolean;
  /** 저장하지 않은 변경 행: 검색·비활성 필터와 관계없이 보인다. */
  pinned: ReadonlySet<string>;
}

/** 순서 → 코드가 있는(저장된) 조직 먼저 → 코드 → key */
const order = <T extends TreeInput>(left: T, right: T) =>
  left.sortOrder - right.sortOrder || Number(!left.code) - Number(!right.code)
  || left.code.localeCompare(right.code) || left.key.localeCompare(right.key);

export function buildTree<T extends TreeInput>(items: T[]): TreeLine<T>[] {
  const keys = new Set(items.map(item => item.key));
  const children = new Map<string | null, T[]>();
  for (const item of items) {
    const parent = item.parentKey !== null && keys.has(item.parentKey) && item.parentKey !== item.key ? item.parentKey : null;
    children.set(parent, [...children.get(parent) ?? [], item]);
  }
  for (const list of children.values()) list.sort(order);
  const lines: TreeLine<T>[] = [];
  const seen = new Set<string>();
  const visit = (item: T, depth: number, guides: boolean[], last: boolean, path: string[]) => {
    seen.add(item.key);
    const nested = (children.get(item.key) ?? []).filter(child => !seen.has(child.key));
    const line: TreeLine<T> = { item, depth, guides, last, hasChildren: nested.length > 0, path: [...path, item.key] };
    lines.push(line);
    const childGuides = depth === 0 ? [] : [...guides, !last];
    nested.forEach((child, index) => {
      if (!seen.has(child.key)) visit(child, depth + 1, childGuides, index === nested.length - 1, line.path);
    });
  };
  const roots = children.get(null) ?? [];
  roots.forEach(root => visit(root, 0, [], true, []));
  // 순환으로 최상위에 닿지 못한 조직은 입력 순서대로 최상위에 둔다.
  for (const item of [...items].sort(order)) if (!seen.has(item.key)) visit(item, 0, [], true, []);
  return lines;
}

export function visibleLines<T extends TreeInput>(lines: TreeLine<T>[], options: VisibleOptions): TreeLine<T>[] {
  const query = options.query.trim().toLowerCase();
  const byKey = new Map(lines.map(line => [line.item.key, line]));
  const inactiveChain = (line: TreeLine<T>) => line.path.some(key => byKey.get(key)?.item.active === false);
  const matches = (line: TreeLine<T>) => !query
    || line.item.name.toLowerCase().includes(query) || line.item.code.toLowerCase().includes(query);
  const keep = new Set<string>();
  for (const line of lines) {
    const passes = options.pinned.has(line.item.key)
      || ((options.includeInactive || !inactiveChain(line)) && matches(line));
    if (passes) line.path.forEach(key => keep.add(key));
  }
  return lines.filter(line => keep.has(line.item.key)
    && (query !== '' || !line.path.slice(0, -1).some(key => options.collapsed.has(key))));
}

export function descendantKeys<T extends TreeInput>(items: T[], key: string): Set<string> {
  const result = new Set<string>();
  const queue = [key];
  while (queue.length) {
    const current = queue.shift()!;
    for (const item of items) {
      if (item.parentKey === current && item.key !== key && !result.has(item.key)) { result.add(item.key); queue.push(item.key); }
    }
  }
  return result;
}

export function parentCandidates<T extends TreeInput>(items: T[], key: string): T[] {
  const excluded = descendantKeys(items, key);
  return buildTree(items).map(line => line.item).filter(item => item.key !== key && !excluded.has(item.key) && item.active);
}

export function nextSortOrder<T extends TreeInput>(items: T[], parentKey: string | null): number {
  return items.filter(item => item.parentKey === parentKey).reduce((maximum, item) => Math.max(maximum, item.sortOrder), 0) + 1;
}
