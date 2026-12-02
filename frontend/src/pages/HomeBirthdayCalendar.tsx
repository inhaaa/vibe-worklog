import { useId, useState, type KeyboardEvent, type ReactNode } from 'react';
import './HomeBirthdayCalendar.css';

interface HomeBirthdayCalendarProps {
  date: string;
  birthdays: readonly { employeeName: string; date: string }[];
  icon?: ReactNode;
}

const weekdays = ['일', '월', '화', '수', '목', '금', '토'];

export function HomeBirthdayCalendar(props: HomeBirthdayCalendarProps) {
  return <BirthdayMonth key={props.date} {...props} />;
}

function BirthdayMonth({ date, birthdays, icon }: HomeBirthdayCalendarProps) {
  const detailsId = useId();
  const month = date.slice(5, 7);
  const monthNumber = Number(month);
  const today = Number(date.slice(8));
  const [selectedDay, setSelectedDay] = useState(today);
  const monthKey = date.slice(0, 7);
  const boundary = new Date(`${monthKey}-01T00:00:00Z`);
  const offset = boundary.getUTCDay();
  boundary.setUTCMonth(monthNumber, 0);
  const lastDay = boundary.getUTCDate();
  const weekCount = Math.ceil((offset + lastDay) / weekdays.length);
  const namesByDay = new Map<number, string[]>();

  for (const birthday of birthdays) {
    if (!birthday.date.startsWith(`${month}-`)) continue;
    const day = Number(birthday.date.slice(3));
    const names = namesByDay.get(day);
    if (names) names.push(birthday.employeeName);
    else namesByDay.set(day, [birthday.employeeName]);
  }

  const hasLeapBirthdays = monthNumber === 2 && lastDay === 28 && namesByDay.has(29);
  const activeDay = selectedDay <= lastDay || hasLeapBirthdays ? selectedDay : today;
  const names = namesByDay.get(activeDay) ?? [];
  const dateLabel = (day: number) => `${monthNumber}월 ${day}일`;
  const monthDay = (day: number) => `${month}-${String(day).padStart(2, '0')}`;

  function moveDay(event: KeyboardEvent<HTMLButtonElement>, day: number, column: number) {
    const targets: Record<string, number | undefined> = {
      ArrowLeft: day - 1, ArrowRight: day + 1, ArrowUp: day - 7, ArrowDown: day + 7,
      Home: day - column, End: day + (weekdays.length - 1 - column),
    };
    const target = targets[event.key];
    if (typeof target !== 'number') return;
    event.preventDefault();
    const nextDay = Math.min(lastDay, Math.max(1, target));
    setSelectedDay(nextDay);
    event.currentTarget.closest('table')?.querySelector<HTMLButtonElement>(`[data-day="${nextDay}"]`)?.focus();
  }

  return <div className="t-home-birthday-calendar">
    <p className="t-sr-only" id={`${detailsId}-help`}>방향키로 날짜를 바꿀 수 있습니다.</p>
    <table aria-label={`${monthNumber}월 생일 달력`} aria-describedby={`${detailsId}-help`}>
      <thead><tr>{weekdays.map(weekday => <th key={weekday} scope="col" aria-label={`${weekday}요일`}>{weekday}</th>)}</tr></thead>
      <tbody>{Array.from({ length: weekCount }, (_, week) => <tr key={week}>
        {weekdays.map((weekday, column) => {
          const day = week * weekdays.length + column + 1 - offset;
          if (day < 1 || day > lastDay) return <td key={weekday} />;
          const count = namesByDay.get(day)?.length ?? 0;
          return <td key={weekday}>
            <button type="button" className="t-home-birthday-day" data-day={day} data-birthday={count > 0 || undefined}
              aria-label={count ? `${dateLabel(day)}, 생일 ${count}명` : dateLabel(day)}
              aria-current={day === today ? 'date' : undefined} aria-pressed={day === activeDay} aria-controls={detailsId}
              tabIndex={day === (activeDay <= lastDay ? activeDay : today) ? 0 : -1}
              onClick={() => setSelectedDay(day)} onKeyDown={event => moveDay(event, day, column)}>
              <time dateTime={`${date.slice(0, 4)}-${monthDay(day)}`}>{day}</time>
            </button>
          </td>;
        })}
      </tr>)}</tbody>
    </table>
    {hasLeapBirthdays && <button type="button" className="t-home-birthday-leap"
      aria-pressed={activeDay === 29} aria-controls={detailsId} onClick={() => setSelectedDay(29)}>2월 29일 생일</button>}
    <div className="t-home-birthday-selection" id={detailsId}>
      {icon && <span className="t-home-birthday-selection-icon" aria-hidden="true">{icon}</span>}
      <div className="t-home-birthday-selection-content">
        <h3><time dateTime={monthDay(activeDay)}>{dateLabel(activeDay)}</time></h3>
        {names.length > 0 ? <ul className="t-home-birthday-names" role="list" aria-label="생일자 목록"
          tabIndex={names.length > 6 ? 0 : undefined}>
          {names.map((name, index) => <li key={`${name}-${index}`}>{name}</li>)}
        </ul> : <p className="t-work-home-empty">{namesByDay.size > 0
          ? '이 날짜에는 생일인 사람이 없습니다.' : '이번 달에 등록된 생일이 없습니다.'}</p>}
      </div>
    </div>
    <p className="t-sr-only" role="status">{dateLabel(activeDay)} 생일자 {names.length}명</p>
  </div>;
}
