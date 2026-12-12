import { SelectField } from '../ui';

export type AppointmentCode = string;
export type FieldSetting = 'REQUIRED' | 'OPTIONAL';
export type AppointmentFieldSettings = Record<string, FieldSetting>;
export interface AppointmentType {
  code: AppointmentCode;
  label: string;
  version: number;
  fields: AppointmentFieldSettings;
}

export const personnelCodeFields = [['gradeName', '직급'], ['positionName', '직책'], ['jobName', '직무']] as const;
export type PersonnelCodes = Record<string, { code: string; name: string }[]>;
type CodeValues = Partial<Record<typeof personnelCodeFields[number][0], string | null>>;

export function PersonnelAppointmentFields({ fields, codes, values }: {
  fields: AppointmentFieldSettings;
  codes?: PersonnelCodes;
  values?: CodeValues;
}) {
  return personnelCodeFields.map(([key, label]) => {
    if (!fields[key]) return null;
    const choices = codes?.[key] ?? [];
    const previous = values?.[key] ?? '';
    return <SelectField key={key} label={label} name={key} value={previous} required={fields[key] === 'REQUIRED'}>
      <option value="">선택</option>
      {previous && !choices.some(option => option.name === previous) && <option value={previous}>{previous}</option>}
      {choices.map(option => <option key={option.code} value={option.name}>{option.name}</option>)}
    </SelectField>;
  });
}
