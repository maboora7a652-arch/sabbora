import { act, fireEvent, render } from '@testing-library/react';
import { beforeEach, expect, it } from 'vitest';
import { App } from './App';

let news: Array<{ kind?: string; names?: string[]; answer?: string }>;
const last = () => [...news].reverse().find((n) => n.answer !== undefined)?.answer;
const solve = (...lines: string[]) => act(() => window.sabboraSolve!(lines));
const key = (root: HTMLElement, id: string) => root.querySelector(`[data-key-id="${id}"]`)!;
const press = (root: HTMLElement, ...ids: string[]) => ids.forEach((id) => fireEvent.click(key(root, id)));
const touch = (target: Element, type: string, timeStamp: number) => {
  const e = new Event(type, { bubbles: true, cancelable: true });
  Object.assign(e, { pointerType: 'touch', isPrimary: true });
  Object.defineProperty(e, 'timeStamp', { value: timeStamp });
  act(() => { target.dispatchEvent(e); });
};

beforeEach(() => {
  localStorage.clear();
  news = [];
  window.SabboraHost = { tell: (text) => news.push(JSON.parse(text)) };
});

it('tells the app the answer to a problem it sent', () => {
  render(<App />);
  solve('P_1=\\frac{1}{2}+\\frac{1}{3}=');
  expect(news.some((n) => n.kind === 'sum')).toBe(true);
  expect(last()).toBe('= 5/6');
  solve('0.3P_{1}+5=6 \\times 2');
  expect(last()).toBe('P₁ = 23.33333333');
  solve('x^2-5x+6=0');
  expect(last()).toBe('x = 3 ,  x = 2');
  solve('P_1+P_2=200', '0.3P_1-0.5P_2=5-6');
  expect(last()).toBe('P₁ = 123.75 ,  P₂ = 76.25');
});

it('writes powers of ten and signs as they are printed', () => {
  render(<App />);
  solve('0.9 \\times 1 \\times 10^{9} \\times 365 \\times 24=');
  expect(last()).toBe('= 7.884×10¹²');
  solve('0.000012 \\times 3 - 0.000072=');
  expect(last()).toBe('= −3.6×10⁻⁵');
});

it('writes complex roots with both of their parts', () => {
  render(<App />);
  solve('x^2+2x+5=0');
  expect(last()).toBe('x = −1 + 2i ,  x = −1 − 2i');
  solve('x^2+x+1=0');
  expect(last()).toBe('x = −0.5 + 0.8660254038i ,  x = −0.5 − 0.8660254038i');
});

it('says what is missing and keeps what is on the screen', () => {
  const { container } = render(<App />);
  press(container, '7', 'equals');
  solve('V=IR');
  expect(news.at(-1)).toEqual({ kind: 'missing', names: ['I', 'R'] });
  solve('T_4');
  expect(news.at(-1)).toEqual({ kind: 'nothing', names: [] });
  expect(last()).toBe('= 7');
});

it('drops the names of the page once something else is typed', () => {
  const { container } = render(<App />);
  solve('x^2=9');
  press(container, 'mode', '1', '5', 'add', '6');
  expect(last()).toBe('');
  press(container, 'equals');
  expect(last()).toBe('= 11');
});

it('answers to a touch at once, and takes a touch that flickers for one', () => {
  const { container } = render(<App />);
  const five = key(container, '5');
  touch(five, 'pointerdown', 1000);
  touch(five, 'pointerup', 1040);
  touch(five, 'pointerdown', 1060);
  touch(five, 'pointerup', 1100);
  touch(five, 'click', 1101);
  touch(five, 'pointerdown', 1250);
  touch(five, 'pointerup', 1300);
  press(container, 'equals');
  expect(last()).toBe('= 55');
});
