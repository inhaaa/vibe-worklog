export function RequestBreakTable({ label, rows }: {
  label: string;
  rows: { start: string; end: string }[];
}) {
  return <div className="table-scroll wl-data-sheet">
    <table className="t-correction-comparison" aria-label={label}>
      <thead><tr><th scope="col">휴게 시작</th><th scope="col">휴게 종료</th></tr></thead>
      <tbody>{rows.map(({ start, end }, index) => <tr key={index}><td>{start}</td><td>{end}</td></tr>)}</tbody>
    </table>
  </div>;
}
