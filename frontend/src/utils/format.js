export function formatDate(value) {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  // Q-3: identifica datas de calendário no formato YYYY-MM-DD.
  const isCalendarDate = typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value);
  // Q-3: formata datas de calendário em UTC para preservar o dia recebido da API.
  return isCalendarDate
    ? date.toLocaleDateString('pt-BR', { timeZone: 'UTC' })
    // Q-3: aplica o fuso local aos valores que representam um instante.
    : date.toLocaleDateString('pt-BR');
}

export function formatDateTime(value) {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('pt-BR');
}

// Rótulos das notas (espelha o enum GradeOption do back-end).
export const GRADE_OPTIONS = [
  { value: 'A', label: 'A — Excelente' },
  { value: 'B', label: 'B — Bom' },
  { value: 'C', label: 'C — Regular' },
  { value: 'D', label: 'D — Insuficiente' },
  { value: 'E', label: 'E — Reprovado' },
];
