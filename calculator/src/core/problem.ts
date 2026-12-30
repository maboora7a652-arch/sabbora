/**
 * Part of Sabbora, not of the original Calcios.
 *
 * Turns a problem that was read from handwriting, one LaTeX text per line of writing, into something
 * the calculator can work out: a sum, an equation in one unknown, or a set of equations.
 */
import { evaluateExpression, type EvaluationContext } from './expression';
import type { EqnOutcome, EqnSolutionItem, EqnType } from './eqn';
import { normalizeToCalcios2D } from './latex';
import {
  add, divide, multiply, scalarFromInteger, subtract, zeroStored, serialize,
  type AngleUnit, type Scalar, type VariableName,
} from './value';

export type Problem =
  | { kind: 'sum'; expression: string; angle?: AngleUnit }
  /** One unknown, which the calculator calls X. */
  | { kind: 'solve'; expression: string; names: string[]; angle?: AngleUnit }
  | { kind: 'equations'; type: EqnType; coeffs: Scalar[]; names: string[] }
  /** Cannot be worked out until these are known. */
  | { kind: 'missing'; names: string[] }
  | { kind: 'nothing' };

const GREEK = new Set((
  'alpha beta gamma delta epsilon varepsilon zeta eta theta vartheta iota kappa lambda mu nu xi rho varrho ' +
  'sigma tau upsilon phi varphi chi psi omega Gamma Delta Theta Lambda Xi Sigma Phi Psi Omega ell'
).split(' '));
const ACCENTS = new Set(['overline', 'bar', 'dot', 'ddot', 'vec', 'hat', 'tilde', 'widehat', 'underline', 'overrightarrow']);
const WORDS = new Set(['mathrm', 'text', 'textrm', 'operatorname', 'mathit', 'mathbf', 'mathcal', 'boldsymbol', 'rm']);
const FUNCTIONS = ['arcsin', 'arccos', 'arctan', 'sinh', 'cosh', 'tanh', 'sin', 'cos', 'tan', 'log', 'ln'];
const UNITS = new Set((
  'w kw mw gw v kv mv a ma ka hz khz mhz ghz va kva mva var kvar mvar wh kwh mwh j kj mj n kn pa kpa mpa bar atm ' +
  'm cm mm km kg g s ms min h hr hrs rpm rad deg nm k c f uf nf pf l ml ohm kohm mol lit btu hp pu ' +
  '$ le egp usd usd/h'
).split(' '));

/** The names in the order they first appear in the problem. */
const SLOTS: VariableName[] = ['X', 'Y', 'A', 'B', 'C', 'D', 'E', 'F', 'M'];

interface Side {
  /** In the calculator's own writing, with `«n»` where unknown number n stands. */
  text: string;
  names: number[];
}

/** What stands between equals signs. A chain goes on from the line above or has more than one: a = 2 × 3 = 6. */
type Statement = Side[] & { chain?: boolean };

function group(s: string, from: number): { inside: string; next: number } {
  let i = from;
  while (s[i] === ' ') i++;
  if (s[i] === '{') {
    let depth = 0;
    for (let j = i; j < s.length; j++) {
      if (s[j] === '{') depth++;
      else if (s[j] === '}' && --depth === 0) return { inside: s.slice(i + 1, j), next: j + 1 };
    }
    return { inside: s.slice(i + 1), next: s.length };
  }
  if (s[i] === '\\') {
    const command = /^\\[a-zA-Z]+/.exec(s.slice(i));
    if (command) return { inside: command[0], next: i + command[0].length };
  }
  return { inside: s[i] ?? '', next: i + 1 };
}

function tidy(latex: string): string {
  return latex
    .replace(/<\/?s>|<pad>/g, '')
    .replace(/\\\[|\\\]|\\\(|\\\)|\$/g, ' ')
    .replace(/\\(displaystyle|textstyle|limits|nolimits|,|;|:|!|big|Big|bigg|Bigg|bigl|bigr|Bigl|Bigr)(?![a-zA-Z])/g, ' ')
    .replace(/\\left(?![a-zA-Z])|\\right(?![a-zA-Z])/g, '')
    .replace(/\\(?:lbrack|\{)/g, '(').replace(/\\(?:rbrack|\})/g, ')')
    .replace(/\[/g, (_m, at: number, all: string) => (/\\sqrt\s*$/.test(all.slice(0, at)) ? '[' : '('))
    .replace(/\\begin\s*\{[^}]*\}(?:\s*\{[clr|\s]*\})?|\\end\s*\{[^}]*\}|&/g, ' ')
    .replace(/\^\s*(?:\{\s*\\circ\s*\}|\\circ(?![a-zA-Z]))/g, '°')
    .replace(/\\degree(?![a-zA-Z])/g, '°')
    .replace(/\\%/g, '%')
    .replace(/\\(ast|cdot|bullet)(?![a-zA-Z])|[⋅·*]/g, '\\times ')
    .replace(/\\(approx|simeq|cong|equiv|doteq)(?![a-zA-Z])/g, '=')
    .replace(/(\d),(?=\d{3}(?!\d))/g, '$1')
    // P^2_1 is P_1^2.
    .replace(/([A-Za-z}])\s*\^\s*(\{[^{}]*\}|[0-9a-zA-Z])\s*_\s*(\{[^{}]*\}|[0-9a-zA-Z])/g, '$1_$3^$2');
}

/** Square brackets that were turned round above leave their other half behind. */
function closeSquare(s: string): string {
  let out = '';
  const open: string[] = [];
  for (const c of s) {
    if (c === '[' || c === '(') open.push(c);
    if (c === ')') open.pop();
    if (c === ']') out += open.pop() === '[' ? ']' : ')';
    else out += c;
  }
  return out;
}

class Reader {
  readonly names: string[] = [];

  private name(key: string): string {
    const clean = key.replace(/\s+/g, '').replace(/_\{([^{}])\}/g, '_$1');
    let at = this.names.indexOf(clean);
    if (at < 0) at = this.names.push(clean) - 1;
    return `«${at}»`;
  }

  /** The LaTeX with every unknown marked and every unit gone. */
  mark(s: string): string {
    let out = '';
    let i = 0;
    const afterNumber = () => /[0-9)}%°]\s*$/.test(out) && !/\\[a-zA-Z]+\s*\{[^{}]*\}\s*$/.test(out.replace(/\\frac\s*\{.*$/, ''));
    const tail = (from: number): { text: string; next: number } => {
      // A subscript and primes belong to the name.
      let text = '';
      let j = from;
      for (;;) {
        const rest = s.slice(j);
        const sub = /^\s*_/.exec(rest);
        if (sub) {
          const g = group(s, j + sub[0].length);
          text += `_{${g.inside.replace(/\\(?:mathrm|text|textrm|rm|mathit|operatorname)(?![a-zA-Z])|[{}\s\\]/g, '')}}`;
          j = g.next;
        } else if (s[j] === "'") {
          text += "'";
          j++;
        } else return { text, next: j };
      }
    };
    while (i < s.length) {
      const c = s[i];
      if (c === '\\') {
        const command = /^\\([a-zA-Z]+)/.exec(s.slice(i));
        if (!command) {
          i += 2;
          continue;
        }
        const word = command[1];
        const next = i + command[0].length;
        if (GREEK.has(word)) {
          if (word === 'Omega' && afterNumber() && !/^\s*_/.test(s.slice(next))) {
            i = next;
            continue;
          }
          const t = tail(next);
          out += this.name(`\\${word}${t.text}`);
          i = t.next;
        } else if (ACCENTS.has(word)) {
          const g = group(s, next);
          const t = tail(g.next);
          out += this.name(`${g.inside}${t.text}`);
          i = t.next;
        } else if (WORDS.has(word)) {
          const g = group(s, next);
          const inside = g.inside.replace(/[\s{}~]/g, '');
          if (FUNCTIONS.includes(inside)) {
            out += `\\${inside} `;
            i = g.next;
          } else if (!inside || (UNITS.has(inside.toLowerCase()) && afterNumber())) {
            i = g.next;
            // The power of a unit, as in m^2.
            const power = /^\s*\^\s*/.exec(s.slice(i));
            if (inside && power) i = group(s, i + power[0].length).next;
          } else {
            const t = tail(g.next);
            out += /^\d+$/.test(inside) ? inside : this.name(`${inside}${t.text}`);
            i = t.next;
          }
        } else if (word === 'log' && /^\s*_/.test(s.slice(next))) {
          const g = group(s, next + s.slice(next).indexOf('_') + 1);
          out += `\\log_{${this.mark(g.inside)}}`;
          i = g.next;
        } else {
          out += command[0];
          i = next;
          if (/[a-zA-Z]/.test(s[i] ?? '')) out += ' ';
        }
        continue;
      }
      if (/[a-zA-Z]/.test(c)) {
        const run = /^[a-zA-Z]+/.exec(s.slice(i))![0];
        const known = FUNCTIONS.find((f) => run.toLowerCase().startsWith(f));
        if (known) {
          out += `\\${known} `;
          i += known.length;
          continue;
        }
        const free = !/^\s*[_^('{]/.test(s.slice(i + run.length));
        const lone = /^\s*(?:[,.;)}]|$|\/|\\(?:times|div)(?![a-zA-Z]))/.test(s.slice(i + run.length));
        if (afterNumber() && free && UNITS.has(run.toLowerCase()) && (run.length > 1 || (lone && this.loneUnit(run)))) {
          i += run.length;
          // Units over units, as in km/h.
          const over = /^\s*\/\s*[a-zA-Z]+/.exec(s.slice(i));
          if (over) i += over[0].length;
          continue;
        }
        if (c === 'e' && /^\s*\^/.test(s.slice(i + 1))) {
          out += 'e';
          i++;
          continue;
        }
        const t = tail(i + 1);
        out += this.name(`${c}${t.text}`);
        i = t.next;
        continue;
      }
      out += c;
      i++;
    }
    return out;
  }

  /** 5 A is five amperes, but 5x and 0.3P are products. */
  private loneUnit(letter: string): boolean {
    return 'WVANJ'.includes(letter) && !this.names.some((n) => n.replace(/_.*/, '') === letter);
  }

  side(latex: string): Side {
    const marked = this.mark(dummies(latex))
      .replace(/\\dummy(?![a-zA-Z])/g, ' x ').replace(/\{\s+x/g, '{x').replace(/\\diff(?![a-zA-Z])/g, ' dx ')
      // 2 3/4 is two and three quarters, but 2 x/4 and 0.5 3/4 are products.
      .replace(/([0-9])\s*\\[dt]?frac(?=\s*\{)/g, (all, before: string, at: number, text: string) => {
        const plain = /^\s*\{\s*\d+\s*\}\s*\{\s*\d+\s*\}/.test(text.slice(at + all.length));
        const whole = /(?:^|[^\d.])\d+$/.test(text.slice(0, at + 1));
        return plain && whole ? all : `${before}\\times \\frac`;
      });
    const text = brackets(open(normalizeToCalcios2D(marked)));
    return { text, names: [...new Set([...text.matchAll(/«(\d+)»/g)].map((m) => Number(m[1])))] };
  }
}

/** Marks the letter that an integral or a sum runs over, which is no unknown. */
function dummies(latex: string): string {
  let s = latex.replace(/\\(?:mathrm|text|rm)\s*\{\s*d\s*\}/g, 'd');
  const over = /\\int(?![a-zA-Z])/.test(s) ? /d\s*([a-zA-Z])(?=\s*(?:[^a-zA-Z_\s]|$))(?!.*d\s*[a-zA-Z](?=\s*(?:[^a-zA-Z_\s]|$)))/.exec(s) : null;
  if (over) {
    s = `${s.slice(0, over.index)}\\diff ${s.slice(over.index + over[0].length)}`
      .replace(/\\frac\s*\{([^{}]*)\\diff\s*\}\s*(\{(?:[^{}]|\{[^{}]*\})*\})/, (_m, top: string, low: string) => `\\frac{${top.trim() || '1'}}${low}\\diff `);
  }
  const letters = [...s.matchAll(/\\(?:sum|prod)\s*_\s*\{?\s*([a-zA-Z])\s*=/g)].map((m) => m[1]);
  if (over) letters.push(over[1]);
  for (const v of letters) s = s.replace(new RegExp(`\\\\[a-zA-Z]+|${v}(?!\\s*_)`, 'g'), (m) => (m === v ? '\\dummy ' : m));
  return s;
}

const NAMED = ['asin', 'acos', 'atan', 'sinh', 'cosh', 'tanh', 'sin', 'cos', 'tan', 'log', 'ln'];

/** Where the bracket that opens at [from] ends. */
function past(s: string, from: number): number {
  let depth = 0;
  for (let i = from; i < s.length; i++) {
    if (s[i] === '(') depth++;
    else if (s[i] === ')' && --depth === 0) return i + 1;
  }
  return s.length;
}

/** People write sin 2x and sin²x; the calculator wants sin(2x) and (sin(x))^(2). */
function brackets(s: string): string {
  let out = '';
  let i = 0;
  while (i < s.length) {
    const word = /^[a-zA-Z]+/.exec(s.slice(i))?.[0];
    if (!word) {
      out += s[i++];
      continue;
    }
    const name = NAMED.find((f) => word.startsWith(f));
    if (!name || (word === 'logb' && s[i + 4] === '(')) {
      // frac, sqrt and the like go through whole, letters one by one.
      const whole = s[i + word.length] === '(' && word.length > 1 ? word : word[0];
      out += whole;
      i += whole.length;
      continue;
    }
    i += name.length;
    let power = '';
    if (s.startsWith('^(', i)) {
      const end = past(s, i + 1);
      power = s.slice(i, end);
      i = end;
    }
    let end = i;
    if (s[i] === '(') end = past(s, i);
    else {
      if (s[end] === '-') end++;
      while (end < s.length && !/[-+×÷=,)/]/.test(s[end]) && !NAMED.some((f) => s.startsWith(f, end))) {
        const inner = /^[a-z]+(?=\()/.exec(s.slice(end))?.[0] ?? '';
        end += inner.length;
        end = s[end] === '(' ? past(s, end) : end + 1;
      }
      // sin sin x
      if (end === i) end = s.length;
    }
    const inside = brackets(s[i] === '(' ? s.slice(i + 1, s[end - 1] === ')' ? end - 1 : end) : s.slice(i, end));
    if (power === '^(-1)' && ['sin', 'cos', 'tan'].includes(name)) out += `a${name}(${inside})`;
    else out += power ? `(${name}(${inside}))${power}` : `${name}(${inside})`;
    i = end;
  }
  return out;
}

/** Splits only outside of braces and brackets, so that the = under a sum stays where it is. */
function splitAt(s: string, by: string): string[] {
  const out = [''];
  let depth = 0;
  for (const c of s) {
    if ('{('.includes(c)) depth++;
    if ('})'.includes(c)) depth = Math.max(0, depth - 1);
    if (c === by && depth === 0) out.push('');
    else out[out.length - 1] += c;
  }
  return out;
}

/** Closes brackets that were left open, and drops dots and commas at the end. */
function open(text: string): string {
  const s = text.replace(/^[.,;:]+(?!\d)/, '').replace(/[.,;:?…]+$/, '').replace(/\\[a-zA-Z]+$/, '');
  let depth = 0;
  for (const c of s) depth += c === '(' ? 1 : c === ')' ? -1 : 0;
  return s + ')'.repeat(Math.max(0, depth));
}

const NUMBER = /^[-+]?\d*\.?\d+(?:×10\^\([-+]?\d+\))?%?$/;
const isNumber = (s: Side) => NUMBER.test(s.text);
/** A name by itself, or one that says what it depends on: P, C(P). */
const isLabel = (s: Side) => /^«\d+»(?:\((?:«\d+»|\d+)(?:,«\d+»)*\))?$/.test(s.text);

function statements(lines: string[], reader: Reader): Statement[] {
  const out: Statement[] = [];
  for (const line of lines) {
    const parts = closeSquare(tidy(line))
      .split(/\\\\|\\(?:Rightarrow|rightarrow|Longrightarrow|longrightarrow|to|implies|therefore|because|quad|qquad|Leftrightarrow|iff)(?![a-zA-Z])|;/)
      .flatMap((part) => (splitAt(part, '=').length > 2 ? splitAt(part, ',') : [part]));
    for (const part of parts) {
      const written = splitAt(part, '=');
      const sides: Statement = written.map((side) => reader.side(side)).filter((side) => side.text !== '');
      sides.chain = sides.length > 2 || (sides.length === 2 && !written[0].trim());
      if (sides.length) out.push(sides);
    }
  }
  return out;
}

function context(values: Partial<Record<VariableName, Scalar>>, angle: AngleUnit): EvaluationContext {
  const zero = zeroStored();
  const variables = Object.fromEntries(SLOTS.map((v) => [v, values[v] ? serialize(values[v]!) : zero]));
  return { angle, variables: variables as EvaluationContext['variables'], ans: zero };
}

const whole = scalarFromInteger;

function near(a: Scalar, b: Scalar): boolean {
  const gap = a.decimal.minus(b.decimal).abs();
  return gap.lte(a.decimal.abs().plus(b.decimal.abs()).plus(1).times('1e-18'));
}

/** The numbers in front of X³, X², X and 1 where the text is such a sum, or null. */
function polynomial(expression: string, angle: AngleUnit): Scalar[] | null {
  try {
    const at = (x: number) => evaluateExpression(expression, context({ X: whole(x) }, angle));
    const f = [0, 1, 2, 3].map(at);
    const step = (v: Scalar[]) => v.slice(1).map((x, i) => subtract(x, v[i]));
    const d1 = step(f);
    const d2 = step(d1);
    const d3 = step(d2);
    const a = divide(d3[0], whole(6));
    const b = divide(subtract(d2[0], d3[0]), whole(2));
    const c = add(subtract(d1[0], divide(d2[0], whole(2))), divide(d3[0], whole(3)));
    const all = [a, b, c, f[0]];
    const fits = [-3, 5, 11].every((x) => {
      const guess = all.reduce((sum, k) => add(multiply(sum, whole(x)), k), whole(0));
      return near(guess, at(x));
    });
    return fits ? all : null;
  } catch {
    return null;
  }
}

const isZero = (s: Scalar) => s.decimal.abs().lte('1e-25');

function linear(expressions: string[], count: number, angle: AngleUnit): Scalar[] | null {
  const slots = SLOTS.slice(0, count);
  try {
    const rows = expressions.map((expression) => {
      const at = (values: number[]) => evaluateExpression(
        expression, context(Object.fromEntries(slots.map((v, i) => [v, whole(values[i])])), angle),
      );
      const zero = at(slots.map(() => 0));
      const row = slots.map((_v, i) => subtract(at(slots.map((_w, j) => (i === j ? 1 : 0))), zero));
      for (const values of [[2, 3, 5], [-1, 4, 7]]) {
        const guess = row.reduce((sum, k, i) => add(sum, multiply(k, whole(values[i]))), zero);
        if (!near(guess, at(values.slice(0, count)))) throw new Error('not linear');
      }
      return [...row, multiply(zero, whole(-1))];
    });
    return rows.flat();
  } catch {
    return null;
  }
}

export function understand(lines: string[]): Problem {
  const reader = new Reader();
  const all = statements(lines, reader);
  const angle: AngleUnit | undefined = lines.some((l) => /sin|cos|tan/.test(l) && /\\pi/.test(l)) ? 'RAD' : undefined;
  const nameOf = (n: number) => reader.names[n];

  /** Values that are given, as in P = 5. */
  const given = new Map<number, string>();
  for (const sides of all) {
    const label = sides.find((s) => /^«\d+»$/.test(s.text));
    const value = sides[sides.length - 1];
    if (label && isNumber(value)) given.set(label.names[0], value.text);
  }
  const fill = (text: string, slots: number[], using: Map<number, string>) => text.replace(/«(\d+)»/g, (_m, n: string) => {
    const at = slots.indexOf(Number(n));
    return at >= 0 ? `(${SLOTS[at]})` : `(${using.get(Number(n)) ?? '0'})`;
  }).replace(/\(([A-Z])\)/g, (_m, v: string, at: number, text2: string) => (
    // The brackets are only needed where a name would run into the one before it.
    /[A-Za-z]$/.test(text2.slice(0, at)) ? `(${v})` : v
  ));

  const none = new Map<number, string>();

  // A set of equations comes first: each of them alone has too many unknowns.
  const equations = all.filter((s) => s.length === 2 && s.some((x) => x.names.length) && !s.some((x) => isLabel(x)) );
  const manyWithLabels = all.filter((s) => s.length === 2 && s.some((x) => x.names.length) && !(s.some(isLabel) && s.some(isNumber)));
  for (const set of [manyWithLabels, equations]) {
    const names = [...new Set(set.flatMap((s) => s.flatMap((x) => x.names)))].filter((n) => !given.has(n)).sort((a, b) => nameOf(a).localeCompare(nameOf(b), 'en'));
    if ((names.length === 2 || names.length === 3) && set.length === names.length) {
      const coeffs = linear(set.map((s) => `(${fill(s[0].text, names, given)})-(${fill(s[1].text, names, given)})`), names.length, angle ?? 'DEG');
      if (coeffs) return { kind: 'equations', type: names.length === 2 ? 'lin2' : 'lin3', coeffs, names: names.map(nameOf) };
    }
  }

  let missing: string[] | null = null;
  let number: Side | null = null;
  // The last line that can be worked out: the lines above it lead to it.
  for (const sides of [...all].reverse()) {
    const numeric = sides.filter((s) => s.names.length === 0);
    const named = sides.filter((s) => s.names.length > 0);
    if (named.every(isLabel) && numeric.length) {
      const work = [...numeric].reverse().find((s) => !isNumber(s));
      if (work) return { kind: 'sum', expression: work.text, angle };
      number ??= numeric[numeric.length - 1];
      continue;
    }
    // In a chain every part has the same value, so letters in its other parts do not matter.
    const step = sides.chain ? [...numeric].reverse().find((s) => !isNumber(s)) : undefined;
    if (step) return { kind: 'sum', expression: step.text, angle };
    if (sides.length === 1 && isLabel(sides[0])) continue;
    for (const using of [none, given]) {
      const unknown = [...new Set(sides.flatMap((s) => s.names))].filter((n) => !using.has(n));
      const free = sides.filter((s) => !isLabel(s));
      if (sides.length > 1 && free.length === 1) {
        // P = 5Q: worked out once Q is given.
        const rest = free[0].names.filter((n) => !using.has(n));
        if (rest.length === 0) return { kind: 'sum', expression: fill(free[0].text, [], using), angle };
        if (rest.length > 0 && using === given) missing ??= rest.map(nameOf);
        continue;
      }
      if (unknown.length === 0) return { kind: 'sum', expression: fill(free[free.length - 1].text, [], using), angle };
      if (sides.length === 1 || unknown.length > 1) {
        if (using === given) missing ??= unknown.map(nameOf);
        continue;
      }
      const [left, right] = sides.slice(-2).map((s) => fill(s.text, unknown, using));
      const names = unknown.map(nameOf);
      const k = polynomial(`(${left})-(${right})`, angle ?? 'DEG');
      if (k && !isZero(k[0])) return { kind: 'equations', type: 'cubic', coeffs: k, names };
      if (k && !isZero(k[1])) return { kind: 'equations', type: 'quad', coeffs: k.slice(1), names };
      return { kind: 'solve', expression: `${left}=${right}`, names, angle };
    }
  }
  if (missing) return { kind: 'missing', names: missing };
  return number ? { kind: 'sum', expression: number.text, angle } : { kind: 'nothing' };
}

const SMALL: Record<string, string> = Object.fromEntries([...'0123456789'].map((d, i) => [d, String.fromCharCode(0x2080 + i)]));
const LETTERS: Record<string, string> = {
  alpha: 'α', beta: 'β', gamma: 'γ', delta: 'δ', epsilon: 'ε', varepsilon: 'ε', zeta: 'ζ', eta: 'η', theta: 'θ', vartheta: 'θ',
  iota: 'ι', kappa: 'κ', lambda: 'λ', mu: 'μ', nu: 'ν', xi: 'ξ', rho: 'ρ', varrho: 'ρ', sigma: 'σ', tau: 'τ', upsilon: 'υ',
  phi: 'φ', varphi: 'φ', chi: 'χ', psi: 'ψ', omega: 'ω', Gamma: 'Γ', Delta: 'Δ', Theta: 'Θ', Lambda: 'Λ', Xi: 'Ξ',
  Sigma: 'Σ', Phi: 'Φ', Psi: 'Ψ', Omega: 'Ω', ell: 'l',
};

/** A name as it is written: P_1 is P₁, P_{out} is Pout. */
export function showName(name: string): string {
  return name
    .replace(/\\([a-zA-Z]+)/g, (_m, w: string) => LETTERS[w] ?? w)
    .replace(/_(?:\{([^{}]*)\}|(.))/g, (_m, a?: string, b?: string) => {
      const sub = a ?? b ?? '';
      return /^\d+$/.test(sub) ? [...sub].map((d) => SMALL[d]).join('') : sub;
    });
}

/** The answers among what the calculator lists for a set of equations. It also gives the top or bottom of the curve. */
export function roots(outcome: EqnOutcome): EqnSolutionItem[] {
  return outcome.status === 'solved' ? outcome.items.filter((item) => !/M(?:in|ax)|Value/i.test(item.label)) : [];
}
