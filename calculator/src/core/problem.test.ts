import { describe, expect, it } from 'vitest';
import { calculatorReducer, createInitialState } from './calculator';
import { roots, showName, understand, type Problem } from './problem';

const sum = (...lines: string[]) => {
  const p = understand(lines);
  return p.kind === 'sum' ? p.expression : p;
};
const answer = (...lines: string[]) => {
  const p = understand(lines);
  const s = calculatorReducer(createInitialState(), { type: 'load-problem', problem: p });
  if (p.kind === 'equations') return s.eqn?.outcome?.status === 'solved' ? roots(s.eqn.outcome).map((i) => i.scalar!.decimal.toNumber()) : s.eqn?.outcome?.status;
  const r = s.solvePrompt?.root ?? s.result;
  return r ? Number(r.decimal) : null;
};
const names = (p: Problem) => ('names' in p ? p.names : null);

describe('a sum', () => {
  it('is worked out, with or without an equals sign', () => {
    expect(answer('2+3 \\times 4')).toBe(14);
    expect(answer('\\[ \\frac{1}{2}+\\frac{1}{3}= \\]')).toBeCloseTo(5 / 6);
    expect(answer('<s>\\sqrt{16}+5^{2}=?')).toBe(29);
    expect(answer('5!')).toBe(120);
  });

  it('is found behind the name it belongs to', () => {
    expect(sum('P_{out}=3000 \\times 0.33=')).toBe('3000×0.33');
    expect(sum('T_4 \\rightarrow P_1=1-0.7=')).toBe('1-0.7');
    expect(sum('\\eta = \\frac{21.5}{30}')).toBe('frac(21.5,30)');
    expect(sum('C_1(P_1)=80+7 \\times 5')).toBe('80+7×5');
  });

  it('is checked again when its answer is written already', () => {
    expect(answer('P_1=1-0.7=0.3')).toBeCloseTo(0.3);
    expect(answer('0.9 \\times 1 \\times 10^{9} \\times 365 \\times 24=7.88\\times 10^{12}')).toBeCloseTo(7.884e12);
  });

  it('does not mind what was misread at the other end of its line', () => {
    expect(sum('\\rho_{out}=3000\\times 0.33=990.1m/s')).toBe('3000×0.33');
    expect(sum('=\\frac{2\\times 10}{2}=21.526K_{w}')).toBe('frac(2×10,2)');
    expect(sum(',P_{max}=800kw')).toBe('800');
    // Two sides alone are an equation.
    expect(answer('2 \\times 6=3x')).toBe(4);
  });

  it('loses its units', () => {
    expect(sum('=\\frac{2 \\times 10}{9500}=21.526 Kw')).toBe('frac(2×10,9500)');
    expect(sum('300 MW+250 MW')).toBe('300+250');
    expect(sum('P=5 V \\times 3 A')).toBe('5×3');
    expect(sum('100 \\mathrm{kW}+20 \\text{ kW}')).toBe('100+20');
  });

  it('may miss its last bracket', () => {
    expect(answer('3 \\times (\\tan(\\cos^{-1}0.5)-\\tan(\\cos^{-1}1)')).toBeCloseTo(3 * Math.sqrt(3));
  });

  it('knows mixed numbers from products', () => {
    expect(answer('2\\frac{3}{4}')).toBeCloseTo(2.75);
    expect(answer('0.5\\frac{3}{4}')).toBeCloseTo(0.375);
    expect(answer('\\frac{1}{2}\\frac{3}{4}')).toBeCloseTo(0.375);
  });

  it('takes angles in degrees unless they are written with pi', () => {
    expect(answer('\\sin 30^{\\circ}')).toBeCloseTo(0.5);
    expect(answer('sin(30)')).toBeCloseTo(0.5);
    expect(answer('\\sin^{2}30+\\cos^2 30')).toBeCloseTo(1);
    expect(answer('2\\sin 45 \\cos 45')).toBeCloseTo(1);
    expect(answer('\\sin 2x=1')).toBeCloseTo(45);
    expect(answer('\\sin \\frac{\\pi}{6}')).toBeCloseTo(0.5);
  });

  it('can be an integral, a sum of terms or a logarithm', () => {
    expect(answer('\\int_{0}^{3}x^{2}dx')).toBeCloseTo(9);
    expect(answer('\\int_0^1 t^2 dt=')).toBeCloseTo(1 / 3);
    expect(answer('\\sum_{k=1}^{5}k^{2}')).toBeCloseTo(55);
    expect(answer('\\log_{2}8')).toBeCloseTo(3);
    expect(answer('\\ln e^{2}')).toBeCloseTo(2);
    expect(answer('\\int_{1}^{2}\\frac{dx}{x^{2}}')).toBeCloseTo(0.5);
    expect(answer('\\int_{0}^{1}(3v^2+1)dv')).toBeCloseTo(2);
  });

  it('reads commas between thousands, square brackets and percent', () => {
    expect(answer('1,500 \\times 2')).toBe(3000);
    expect(answer('2[3+4(1+1)]')).toBe(22);
    expect(answer('200 \\times 15\\%')).toBeCloseTo(30);
  });
});

describe('an equation', () => {
  it('in one unknown is solved, whatever its name', () => {
    expect(answer('2x+3=11')).toBeCloseTo(4);
    expect(answer('0.3P_1+5=6 \\times 2')).toBeCloseTo(70 / 3);
    expect(answer('\\frac{12}{R_2}=4')).toBeCloseTo(3);
    expect(answer('2^{n}=1024')).toBeCloseTo(10);
    expect(names(understand(['0.3P_{1}=6']))).toEqual(['P_1']);
  });

  it('of the second or third degree gives all its roots', () => {
    expect(answer('x^{2}-5x+6=0')).toEqual([3, 2]);
    expect(answer('x^2=9')).toEqual([3, -3]);
    expect(answer('250+5P_{2}+0.25P_{2}^{2}=300')).toHaveLength(2);
    expect((answer('x^3-6x^2+11x-6=0') as number[]).map(Math.round).sort()).toEqual([1, 2, 3]);
  });

  it('uses values that are given on other lines', () => {
    expect(answer('P_2=20', '7+0.2P_1=6+0.3P_2')).toBeCloseTo(25);
    expect(answer('C=250+5P', 'P=100')).toBe(750);
    expect(answer('V=IR', 'I=2', 'R=5')).toBe(10);
  });

  it('with two unknowns needs a second one', () => {
    const p = understand(['7+0.2P_1=6+0.3P_2']);
    expect(p).toEqual({ kind: 'missing', names: ['P_1', 'P_2'] });
    expect(understand(['P=\\frac{1}{2}\\rho A v^{3}c_{p}']).kind).toBe('missing');
  });
});

describe('a set of equations', () => {
  it('is solved together', () => {
    expect(answer('x+y=10', 'x-y=2')).toEqual([6, 4]);
    expect(answer('\\begin{cases}2a+b=7\\\\ a-b=-1\\end{cases}')).toEqual([2, 3]);
    expect(answer('P_1+P_2=200', '0.3P_1-0.5P_2=5-6')).toEqual([123.75, 76.25]);
    expect(answer('x+y+z=6', '2x-y=0', 'z=3')).toEqual([1, 2]);
    expect(answer('x+y+z=6', '2x-y=0', 'z-x=2')).toEqual([1, 2, 3]);
  });
  it('says so when there is no answer', () => {
    expect(answer('x+y=1', 'x+y=2')).toBe('no-solution');
  });
  it('can say y by itself', () => {
    expect(answer('y=2x+1', 'y=x+4')).toEqual([3, 7]);
  });
});

describe('many lines', () => {
  it('give the last one that can be worked out', () => {
    expect(sum('P=VI', '=5 \\times 10')).toBe('5×10');
    expect(sum('3+4', '5+6=')).toBe('5+6');
  });
  it('with nothing to work out say so', () => {
    expect(understand([]).kind).toBe('nothing');
    expect(understand(['']).kind).toBe('nothing');
    expect(understand(['T_4']).kind).toBe('nothing');
    expect(sum('P_{sim}=300 MW')).toBe('300');
  });
});

it('shows names as they are written', () => {
  expect(showName('P_1')).toBe('P₁');
  expect(showName('P_{out}')).toBe('Pout');
  expect(showName('\\eta')).toBe('η');
});
