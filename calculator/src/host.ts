/** Part of Sabbora: the way between the calculator and the app that shows it. */
import { deserialize } from './core/value';
import { formatActiveEqnItemDisplay, formatActiveResult, type CalculatorState } from './core/calculator';
import { formatDecimal, toSuperscript, type DisplayValue } from './core/format';
import { roots, showName, type Problem } from './core/problem';

/** What the app is told: what became of a problem it sent, or the answer that is on the screen now. */
export type News = { kind: Problem['kind']; names: string[] } | { answer: string };

declare global {
  interface Window {
    /** Put there by the tablet app. */
    SabboraHost?: { tell(news: string): void };
    /** Called by the tablet app with the lines of a problem, in LaTeX. */
    sabboraSolve?: (lines: string[]) => void;
  }
}

export function listen(solve: (lines: string[]) => void): () => void {
  window.sabboraSolve = solve;
  return () => {
    delete window.sabboraSolve;
  };
}

export function tell(news: News): void {
  const text = 'names' in news ? { ...news, names: news.names.map(showName) } : news;
  window.SabboraHost?.tell(JSON.stringify(text));
}

const LAST_WINDOW = 'calcios-window';

/** On the laptop the calculator has a window of its own. Opening it again closes the one before, which may be out of sight. */
export function onlyWindow(): () => void {
  if (window.SabboraHost || !location.protocol.startsWith('file')) return () => undefined;
  const mine = String(Date.now() + Math.random());
  const heard = (e: StorageEvent) => {
    if (e.key === LAST_WINDOW && e.newValue !== mine) window.close();
  };
  window.addEventListener('storage', heard);
  try {
    window.localStorage.setItem(LAST_WINDOW, mine);
  } catch {
    // Then there may be two of them.
  }
  return () => window.removeEventListener('storage', heard);
}

/** The answer in one line of plain text, with the names from the page. Empty when there is none. */
export function answerOf(state: CalculatorState, problem: Problem | null): string {
  return answerText(state, problem)
    .replace(/\^(-?\d+)/g, (_m, power: string) => toSuperscript(power))
    .replace(/-/g, '−');
}

function answerText(state: CalculatorState, problem: Problem | null): string {
  if (state.screen !== 'normal' || state.error) return '';
  const solved = state.solvePrompt;
  if (solved) {
    if (solved.stage !== 'solved' || !solved.root) return '';
    const name = problem?.kind === 'solve' && solved.sourceExpr === problem.expression ? showName(problem.names[0]) : solved.targetVar ?? 'X';
    return `${name} = ${decimal(state, solved.root)}`;
  }
  if (state.eqn) {
    const outcome = state.eqn.outcome;
    if (!outcome) return '';
    const items = roots(outcome);
    const ours = problem?.kind === 'equations' && sameNumbers(state, problem) ? problem.names.map(showName) : null;
    const number = (value: Parameters<typeof formatDecimal>[0]) => formatDecimal(value, state.numberFormat, state.decimalMark);
    const values = items.map((item) => {
      const shown = plain(formatActiveEqnItemDisplay(state, item));
      if (shown) return shown;
      if (item.scalar) return number(item.scalar);
      const parts = item.complexParts;
      return parts ? `${number(parts.re)} ${parts.im.decimal.isNegative() ? '−' : '+'} ${number(parts.im).replace(/^[-−]/, '')}i` : '';
    });
    if (values.includes('')) return '';
    return items.map((item, i) => {
      const name = ours ? (ours.length > 1 ? ours[i] : ours[0]) : item.label;
      return `${name} = ${values[i]}`;
    }).join(' ,  ');
  }
  if (state.phase !== 'result') return '';
  const shown = formatActiveResult(state);
  if (!shown) return '';
  const text = plain(shown) ?? (state.result ? decimal(state, state.result) : '');
  return text && `= ${text}`;
}

function sameNumbers(state: CalculatorState, problem: Extract<Problem, { kind: 'equations' }>): boolean {
  const coeffs = state.eqn?.coeffs ?? [];
  return state.eqn?.type === problem.type && coeffs.every((c, i) => deserialize(c).decimal.eq(problem.coeffs[i].decimal));
}

function decimal(state: CalculatorState, value: Parameters<typeof deserialize>[0]): string {
  return formatDecimal(deserialize(value), state.numberFormat, state.decimalMark);
}

/** Null for what cannot be written in one line. */
function plain(value: DisplayValue): string | null {
  switch (value.type) {
    case 'text':
      return value.text;
    case 'fraction':
      return `${value.sign}${value.numerator}/${value.denominator}`;
    case 'mixed-fraction':
      return `${value.sign}${value.whole} ${value.numerator}/${value.denominator}`;
    case 'pair':
      return `${value.label1}${value.value1} ,  ${value.label2}${value.value2}`;
    case 'complex-2d': {
      const re = value.re && plain(value.re);
      const im = value.im && plain(value.im);
      if (value.form !== 'rect' || !im) return null;
      const i = im === '1' ? 'i' : `${im}i`;
      return re && re !== '0' ? `${re} ${value.imSign ?? '+'} ${i}` : `${value.imSign === '−' ? '−' : ''}${i}`;
    }
    default:
      return null;
  }
}
