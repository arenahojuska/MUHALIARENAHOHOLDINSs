// The plain-English sentence on every action's row, like: Type "tester" into the "Username" field.
import type { RawAction, RawBankItem, RawCatalog, RawLocator, RawStep } from '../api/raw';
import { typeOf } from './model';

const q = (v: unknown) => `“${String(v ?? '').replace(/\s*\n\s*/g, ', ')}”`;

/** What the action works on: the "Save" button, the "Start date" field … */
export function target(l: RawLocator | null | undefined, bank: RawBankItem[]): string {
  if (!l) return 'the element';
  if (l.type === 'object_bank') return q(bank.find((b) => b.id === l.bankId)?.name ?? l.bankName ?? 'an Object Bank item');
  if (!l.value?.trim()) return 'the element';
  const pick = l.pick === 'first' ? 'the first ' : l.pick === 'last' ? 'the last ' : l.pick === 'nth' ? `number ${(l.nth ?? 0) + 1} of ` : 'the ';
  switch (l.type) {
    case 'role': return `${pick}${q(l.value)} ${l.role ?? 'element'}`;
    case 'label': case 'placeholder': return `${pick}${q(l.value)} field`;
    case 'text': return `${pick}text ${q(l.value)}`;
    case 'alt': return `${pick}picture ${q(l.value)}`;
    case 'css': case 'xpath': return `${pick}element`;
    default: return `${pick}element ${q(l.value)}`;
  }
}

/** The tester's own description always wins. */
export function sentence(a: RawAction, catalog: RawCatalog, step: RawStep, bank: RawBankItem[]): string {
  if (a.description?.trim()) return a.description.trim();
  const t = typeOf(a, catalog);
  if (!t) return 'Choose what this action does';
  const f = a.fields;
  const e = target(a.locator, bank);
  const inner = (key: string) => f[key] as RawLocator | undefined;
  /** A dropdown's chosen words, in small letters. */
  const o = (key: string) => {
    const field = t.fields.find((x) => x.key === key);
    const value = String(f[key] ?? field?.defaultValue ?? '');
    return (field?.options?.find((x) => x.value === value)?.label ?? value).toLowerCase();
  };
  const row = () => (f.rowBy === 'text' ? `the row with ${q(f.rowText)}` : `row ${f.row ?? 1}`);
  const col = () => (f.colBy === 'number' ? `column ${f.column ?? 1}` : `column ${q(f.header)}`);
  const n = (v: unknown) => String(v ?? '…');
  const value = String(f.value || 'the value');
  const x = q(f.expected);
  // checks, said the other way round when NOT is on
  const check = (yes: string, no: string) => `Check ${f.not === true ? no : yes}`;
  const is = (what: string, subject = e) => check(`${subject} is ${what}`, `${subject} isn't ${what}`);
  const has = (what: string, subject = e) => check(`${subject} has ${what}`, `${subject} doesn't have ${what}`);
  const contains = (what: string, subject = e) => check(`${subject} contains ${what}`, `${subject} doesn't contain ${what}`);

  const say: Record<string, () => string> = {
    // pages
    open_url: () => `Open ${f.url || 'a web page'}`,
    go_back: () => 'Go back one page',
    go_forward: () => 'Go forward one page',
    reload: () => 'Reload the page',
    get_title: () => 'Read the page title',
    get_url: () => "Read the page's address",
    // mouse
    click: () => `Click ${e}`,
    double_click: () => `Double-click ${e}`,
    right_click: () => `Right-click ${e}`,
    tap: () => `Tap ${e}`,
    hover: () => `Move the mouse over ${e}`,
    focus: () => `Put the cursor in ${e}`,
    blur: () => `Take the cursor out of ${e}`,
    scroll_into_view: () => `Scroll to ${e}`,
    drag_drop: () => `Drag ${e} to ${f.to === 'xy' ? `${n(f.x)}, ${n(f.y)}` : target(inner('target'), bank)}`,
    mouse_move: () => `Move the mouse to ${n(f.x)}, ${n(f.y)}`,
    mouse_down: () => `Press the ${o('button')} mouse button and keep it down`,
    mouse_up: () => `Let go of the ${o('button')} mouse button`,
    mouse_wheel: () => `Turn the mouse wheel ${n(f.deltaY)} px down, ${n(f.deltaX)} px across`,
    scroll_page: () => (String(f.direction).startsWith('to_') ? `Scroll ${o('direction')} of the page` : `Scroll the page ${o('direction')} ${n(f.amount)} px`),
    // keyboard and forms
    fill: () => `Type ${q(f.text)} into ${e}`,
    type_slowly: () => `Type ${q(f.text)} into ${e}, one key at a time`,
    clear: () => `Empty ${e}`,
    press_key: () => `Press ${f.key || 'a key'}${a.locator ? ` on ${e}` : ''}`,
    check: () => `Tick ${e}`,
    uncheck: () => `Untick ${e}`,
    select_option: () => `Choose ${q(f.values)} in ${e}`,
    key_down: () => `Press ${f.key || 'a key'} and keep it down`,
    key_up: () => `Let go of ${f.key || 'a key'}`,
    insert_text: () => `Put ${q(f.text)} ${a.locator ? `into ${e}` : 'at the cursor'}`,
    set_checked: () => `Make sure ${e} is ${String(f.checked) === 'false' ? 'not ticked' : 'ticked'}`,
    clear_files: () => `Take the files out of ${e}`,
    copy: () => `Copy the text of ${e}`,
    paste: () => `Paste into ${e}`,
    upload_file: () => `Upload ${q(String(f.file ?? 'a file').replace(/^test:/, ''))} in ${e}`,
    // dialogs, frames, tabs
    accept_dialog: () => `Press OK on the dialog${f.promptText ? `, after typing ${q(f.promptText)}` : ''}`,
    dismiss_dialog: () => 'Press Cancel on the dialog',
    get_dialog_text: () => "Read the dialog's message",
    auto_dialogs: () => (f.mode === 'off' ? 'Stop handling dialogs by themselves' : `${f.mode === 'dismiss' ? 'Dismiss' : 'Accept'} every dialog from here on`),
    switch_frame: () => `Go inside the iFrame${f.by === 'name' ? ` ${q(f.frameName)}` : f.by === 'url' ? ` at ${q(f.frameUrl)}` : ''}`,
    switch_parent_frame: () => 'Go out of the iFrame, one level up',
    switch_main_frame: () => 'Go back to the page, out of every iFrame',
    wait_new_tab: () => 'Wait for the next action to open a new tab, and switch to it',
    switch_tab: () => `Switch to ${f.by === 'title' ? `the tab called ${q(f.title)}` : f.by === 'url' ? `the tab at ${q(f.url)}` : `tab ${n(f.index)}`}`,
    close_tab: () => 'Close this tab',
    open_new_tab: () => `Open a new tab${f.url ? ` at ${f.url}` : ''}`,
    // downloads
    wait_download: () => 'Wait for the next action to start a download',
    save_download: () => `Save the downloaded file${f.name ? ` as ${q(f.name)}` : ''}`,
    verify_download: () => check(`the download: ${o('check')} ${x}`, `this is not true of the download: ${o('check')} ${x}`),
    // read
    get_text: () => `Read the text of ${e}`,
    get_input_value: () => `Read the value in ${e}`,
    get_attribute: () => `Read ${q(f.attribute)} from ${e}`,
    get_css: () => `Read the style ${q(f.property)} of ${e}`,
    get_count: () => `Count the matches for ${e}`,
    get_text_content: () => `Read all the text in ${e}`,
    get_all_texts: () => `Read the text of every match for ${e}`,
    get_bounding_box: () => `Read the place and size of ${e}`,
    get_page_html: () => "Read the page's HTML",
    // tables
    table_headers: () => 'Read the headers of the table',
    table_row_count: () => 'Count the rows of the table',
    table_column_count: () => 'Count the columns of the table',
    table_row_data: () => `Read ${row()} of the table`,
    table_column_data: () => `Read ${col()} of the table`,
    table_cell: () => `Read ${col()} in ${row()}`,
    table_click_cell: () => `Click ${inner('inside')?.value ? target(inner('inside'), bank) : 'the cell'} in ${col()}, ${row()}`,
    table_find_row: () => `Find the row with ${q(f.rowText)}`,
    table_verify_sort: () => is(`sorted ${f.order === 'desc' ? 'descending' : 'ascending'}`, col()),
    // checks
    is_visible: () => is('visible'),
    is_hidden: () => is('hidden'),
    is_enabled: () => is('enabled'),
    is_disabled: () => is('disabled'),
    is_checked: () => is('ticked'),
    is_unchecked: () => is('unticked'),
    is_empty: () => is('empty'),
    is_editable: () => is('editable'),
    is_focused: () => is('in focus'),
    is_attached: () => is('on the page'),
    is_in_viewport: () => is('on screen'),
    text_equals: () => check(`${e} says ${x}`, `${e} doesn't say ${x}`),
    text_contains: () => contains(x),
    value_equals: () => has(`the value ${x}`),
    count_equals: () => check(`there are ${n(f.expected)} matches for ${e}`, `there aren't ${n(f.expected)} matches for ${e}`),
    has_attribute: () => has(`${q(f.name)}${f.value ? ` = ${q(f.value)}` : ''}`),
    title_equals: () => is(x, 'the page title'),
    url_equals: () => is(x, "the page's address"),
    texts_equal: () => is(x, 'the list of texts'),
    selected_values_equal: () => is(x, 'the choice'),
    has_class: () => has(`the class ${x}`),
    contains_class: () => has(`the class ${x} (among others)`),
    has_css: () => has(`the style ${n(f.property)} = ${x}`),
    has_id: () => has(`the id ${x}`),
    has_js_property: () => has(`${n(f.property)} = ${x}`),
    has_accessible_name: () => has(`the accessible name ${x}`),
    has_accessible_description: () => has(`the accessible description ${x}`),
    has_role: () => has(`the role ${n(f.role)}`),
    variable_equals: () => is(x, value),
    variable_not_equals: () => check(`${value} isn't ${x}`, `${value} is ${x}`),
    variable_contains: () => contains(x, value),
    variable_matches: () => check(`${value} matches ${x}`, `${value} doesn't match ${x}`),
    variable_is_empty: () => is('empty', value),
    number_greater: () => is(`more than ${n(f.expected)}`, value),
    number_less: () => is(`less than ${n(f.expected)}`, value),
    number_between: () => is(`between ${n(f.min)} and ${n(f.max)}`, value),
    number_equals: () => is(`${n(f.expected)}${f.tolerance ? ` (give or take ${f.tolerance})` : ''}`, value),
    list_contains: () => contains(x, 'the list'),
    list_length: () => has(`${n(f.expected)} items`, 'the list'),
    list_sorted: () => is(`sorted ${o('order')}`, 'the list'),
    download_name_equals: () => is(x, "the downloaded file's name"),
    download_name_contains: () => contains(x, "the downloaded file's name"),
    dialog_text_equals: () => check(`the dialog says ${x}`, `the dialog doesn't say ${x}`),
    dialog_text_contains: () => contains(x, "the dialog's message"),
    request_made: () => check(`the page sent a request to ${q(f.url)}`, `the page didn't send a request to ${q(f.url)}`),
    response_status_equals: () => is(n(f.expected), `the answer from ${q(f.url)}`),
    // waits
    wait_element: () => `Wait until ${e} is ${o('state')}`,
    wait_url: () => `Wait until the address matches ${q(f.url)}`,
    wait_load_state: () => `Wait for: ${o('state')}`,
    wait_response: () => `Wait for an answer from ${q(f.url)}`,
    wait_request: () => `Wait for a request to ${q(f.url)}`,
    wait_function: () => 'Wait until a JavaScript condition is true',
    wait_until_value: () => {
      const at = step.actions.findIndex((y) => y.id === f.getAction) + 1;
      return `Repeat ${at ? `action ${at}` : 'a Get action'} until its value ${o('condition')}${f.condition === 'not_empty' ? '' : ` ${x}`}`;
    },
    retry_block: () => (String(f.count) === '1' ? 'Repeat the next action until it passes' : `Repeat the next ${n(f.count)} actions until they all pass`),
    wait_time: () => `Pause for ${(a.waitMs / 1000).toLocaleString('en-US')} s`,
  };
  // a type the server adds later still reads well, with its own help text
  return say[t.id]?.() ?? t.help;
}
