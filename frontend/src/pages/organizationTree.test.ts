import { describe, expect, it } from 'vitest';
import { buildTree, descendantKeys, nextSortOrder, parentCandidates, visibleLines } from './organizationTree';
import type { TreeInput } from './organizationTree';

const node = (key: string, parentKey: string | null, sortOrder = 0, active = true, name = key): TreeInput =>
  ({ key, parentKey, name, code: key, sortOrder, active });
const company = [
  node('C', null),
  node('B2', 'C', 2), node('B1', 'C', 1),
  node('T1', 'B1', 1), node('T2', 'B1', 2),
  node('T3', 'B2', 0, false),
];
const shape = (lines: ReturnType<typeof buildTree>) => lines.map(line =>
  `${line.guides.map(open => open ? '│' : ' ').join('')}${line.depth ? line.last ? '└' : '├' : ''}${line.item.key}`);

describe('조직 계층 계산', () => {
  it('상위 다음에 하위를 순서·코드 순으로 놓고 연결선 모양을 계산한다', () => {
    expect(shape(buildTree(company))).toEqual(['C', '├B1', '│├T1', '│└T2', '└B2', ' └T3']);
    const lines = buildTree(company);
    expect(lines.find(line => line.item.key === 'B1')).toMatchObject({ depth: 1, hasChildren: true, path: ['C', 'B1'] });
    expect(lines.find(line => line.item.key === 'T2')).toMatchObject({ depth: 2, hasChildren: false, last: true });
  });

  it('상위를 찾을 수 없거나 순환하는 조직은 최상위에 둔다', () => {
    const broken = [node('A', 'missing'), node('X', 'Y'), node('Y', 'X')];
    expect(buildTree(broken).map(line => [line.item.key, line.depth])).toEqual([['A', 0], ['X', 0], ['Y', 1]]);
  });

  it('접힌 조직의 하위를 숨기고 검색은 일치 항목과 상위 경로를 접힘과 관계없이 보여 준다', () => {
    const lines = buildTree(company);
    const keys = (options: Partial<Parameters<typeof visibleLines>[1]>) => visibleLines(lines, {
      collapsed: new Set(), query: '', includeInactive: true, pinned: new Set(), ...options,
    }).map(line => line.item.key);
    expect(keys({ collapsed: new Set(['B1']) })).toEqual(['C', 'B1', 'B2', 'T3']);
    expect(keys({ query: 't2', collapsed: new Set(['C']) })).toEqual(['C', 'B1', 'T2']);
    expect(keys({ query: '없는 조직' })).toEqual([]);
  });

  it('비활성 조직은 하위까지 숨기되 변경 중인 행은 항상 보인다', () => {
    const lines = buildTree([...company, node('P', 'T3')]);
    const options = { collapsed: new Set<string>(), query: '', includeInactive: false, pinned: new Set<string>() };
    expect(visibleLines(lines, options).map(line => line.item.key)).toEqual(['C', 'B1', 'T1', 'T2', 'B2']);
    expect(visibleLines(lines, { ...options, pinned: new Set(['P']) }).map(line => line.item.key)).toEqual(['C', 'B1', 'T1', 'T2', 'B2', 'T3', 'P']);
  });

  it('상위 조직 후보에서 자기 자신·하위·비활성 조직을 뺀다', () => {
    expect([...descendantKeys(company, 'B1')].sort()).toEqual(['T1', 'T2']);
    expect(parentCandidates(company, 'B1').map(item => item.key)).toEqual(['C', 'B2']);
    expect(parentCandidates(company, 'T1').map(item => item.key)).toEqual(['C', 'B1', 'T2', 'B2']);
  });

  it('새 행의 순서는 같은 상위 아래 최대값 다음이다', () => {
    expect(nextSortOrder(company, 'B1')).toBe(3);
    expect(nextSortOrder(company, 'T1')).toBe(1);
    expect(nextSortOrder(company, null)).toBe(1);
  });
});
