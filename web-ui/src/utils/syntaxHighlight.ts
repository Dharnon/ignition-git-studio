export type TokenKind =
  | "plain"
  | "keyword"
  | "string"
  | "number"
  | "comment"
  | "key"
  | "tag"
  | "attr"
  | "builtin"
  | "punct";

export interface SyntaxToken {
  kind: TokenKind;
  text: string;
}

const PY_KEYWORDS = new Set([
  "and", "as", "assert", "async", "await", "break", "class", "continue", "def",
  "del", "elif", "else", "except", "False", "finally", "for", "from", "global",
  "if", "import", "in", "is", "lambda", "None", "nonlocal", "not", "or", "pass",
  "raise", "return", "True", "try", "while", "with", "yield",
]);

const PY_BUILTINS = new Set([
  "system", "self", "cls", "len", "str", "int", "float", "dict", "list", "set",
  "tuple", "range", "enumerate", "zip", "print", "isinstance", "Exception",
]);

const SQL_KEYWORDS = new Set([
  "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET",
  "DELETE", "CREATE", "ALTER", "DROP", "TABLE", "INDEX", "VIEW", "JOIN",
  "INNER", "LEFT", "RIGHT", "OUTER", "FULL", "ON", "AS", "AND", "OR", "NOT",
  "IN", "IS", "NULL", "ORDER", "BY", "GROUP", "HAVING", "LIMIT", "OFFSET",
  "DISTINCT", "UNION", "ALL", "CASE", "WHEN", "THEN", "ELSE", "END", "ASC",
  "DESC", "BETWEEN", "LIKE", "EXISTS", "COUNT", "SUM", "AVG", "MIN", "MAX",
  "COALESCE", "CAST", "TOP", "WITH",
]);

function tokenizeJson(line: string): SyntaxToken[] {
  const tokens: SyntaxToken[] = [];
  const regex =
    /("(?:\\.|[^"\\])*")(\s*:)?|\b(true|false|null)\b|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?|[{}\[\],:]/g;
  let last = 0;
  let m: RegExpExecArray | null;
  while ((m = regex.exec(line)) !== null) {
    if (m.index > last) {
      tokens.push({ kind: "plain", text: line.slice(last, m.index) });
    }
    if (m[1] !== undefined) {
      if (m[2] !== undefined) {
        tokens.push({ kind: "key", text: m[1] });
        tokens.push({ kind: "punct", text: m[2] });
      } else {
        tokens.push({ kind: "string", text: m[1] });
      }
    } else if (m[3] !== undefined) {
      tokens.push({ kind: "keyword", text: m[3] });
    } else if (/^-?\d/.test(m[0])) {
      tokens.push({ kind: "number", text: m[0] });
    } else {
      tokens.push({ kind: "punct", text: m[0] });
    }
    last = regex.lastIndex;
  }
  if (last < line.length) {
    tokens.push({ kind: "plain", text: line.slice(last) });
  }
  return tokens;
}

function tokenizePython(line: string): SyntaxToken[] {
  const tokens: SyntaxToken[] = [];
  const regex =
    /#.*$|"""[\s\S]*?"""|'''[\s\S]*?'''|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\b\d+(?:\.\d+)?\b|@[A-Za-z_]\w*|\b[A-Za-z_]\w*\b/g;
  let last = 0;
  let m: RegExpExecArray | null;
  while ((m = regex.exec(line)) !== null) {
    if (m.index > last) {
      tokens.push({ kind: "plain", text: line.slice(last, m.index) });
    }
    const text = m[0];
    if (text.startsWith("#")) {
      tokens.push({ kind: "comment", text });
    } else if (text.startsWith('"') || text.startsWith("'")) {
      tokens.push({ kind: "string", text });
    } else if (text.startsWith("@")) {
      tokens.push({ kind: "attr", text });
    } else if (/^\d/.test(text)) {
      tokens.push({ kind: "number", text });
    } else if (PY_KEYWORDS.has(text)) {
      tokens.push({ kind: "keyword", text });
    } else if (PY_BUILTINS.has(text)) {
      tokens.push({ kind: "builtin", text });
    } else {
      tokens.push({ kind: "plain", text });
    }
    last = regex.lastIndex;
  }
  if (last < line.length) {
    tokens.push({ kind: "plain", text: line.slice(last) });
  }
  return tokens;
}

function tokenizeSql(line: string): SyntaxToken[] {
  const tokens: SyntaxToken[] = [];
  const regex =
    /--.*$|'(?:''|[^'])*'|:[A-Za-z_]\w*|\b\d+(?:\.\d+)?\b|\b[A-Za-z_]\w*\b/g;
  let last = 0;
  let m: RegExpExecArray | null;
  while ((m = regex.exec(line)) !== null) {
    if (m.index > last) {
      tokens.push({ kind: "plain", text: line.slice(last, m.index) });
    }
    const text = m[0];
    if (text.startsWith("--")) {
      tokens.push({ kind: "comment", text });
    } else if (text.startsWith("'")) {
      tokens.push({ kind: "string", text });
    } else if (text.startsWith(":")) {
      tokens.push({ kind: "attr", text });
    } else if (/^\d/.test(text)) {
      tokens.push({ kind: "number", text });
    } else if (SQL_KEYWORDS.has(text.toUpperCase())) {
      tokens.push({ kind: "keyword", text });
    } else {
      tokens.push({ kind: "plain", text });
    }
    last = regex.lastIndex;
  }
  if (last < line.length) {
    tokens.push({ kind: "plain", text: line.slice(last) });
  }
  return tokens;
}

function tokenizeXml(line: string): SyntaxToken[] {
  const tokens: SyntaxToken[] = [];
  const regex =
    /<!--[\s\S]*?-->|<\/?[A-Za-z_][\w:.-]*|\/>|>|([A-Za-z_][\w:.-]*)(\s*=\s*)("(?:[^"]*)"|'(?:[^']*)')/g;
  let last = 0;
  let m: RegExpExecArray | null;
  while ((m = regex.exec(line)) !== null) {
    if (m.index > last) {
      tokens.push({ kind: "plain", text: line.slice(last, m.index) });
    }
    const full = m[0];
    if (full.startsWith("<!--")) {
      tokens.push({ kind: "comment", text: full });
    } else if (m[1] !== undefined) {
      tokens.push({ kind: "attr", text: m[1] });
      tokens.push({ kind: "punct", text: m[2] });
      tokens.push({ kind: "string", text: m[3] });
    } else if (full.startsWith("<") || full === ">" || full === "/>") {
      tokens.push({ kind: "tag", text: full });
    } else {
      tokens.push({ kind: "plain", text: full });
    }
    last = regex.lastIndex;
  }
  if (last < line.length) {
    tokens.push({ kind: "plain", text: line.slice(last) });
  }
  return tokens;
}

function tokenizeCss(line: string): SyntaxToken[] {
  const tokens: SyntaxToken[] = [];
  const regex =
    /\/\*[\s\S]*?\*\/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|#[0-9a-fA-F]{3,8}\b|(--[A-Za-z0-9-]+)|([A-Za-z-]+)(\s*:)|\b\d+(?:\.\d+)?(?:px|rem|em|%|vh|vw|s|ms)?\b/g;
  let last = 0;
  let m: RegExpExecArray | null;
  while ((m = regex.exec(line)) !== null) {
    if (m.index > last) {
      tokens.push({ kind: "plain", text: line.slice(last, m.index) });
    }
    const full = m[0];
    if (full.startsWith("/*")) {
      tokens.push({ kind: "comment", text: full });
    } else if (full.startsWith('"') || full.startsWith("'")) {
      tokens.push({ kind: "string", text: full });
    } else if (full.startsWith("#")) {
      tokens.push({ kind: "number", text: full });
    } else if (m[1] !== undefined) {
      tokens.push({ kind: "attr", text: m[1] });
    } else if (m[2] !== undefined) {
      tokens.push({ kind: "key", text: m[2] });
      tokens.push({ kind: "punct", text: m[3] });
    } else {
      tokens.push({ kind: "number", text: full });
    }
    last = regex.lastIndex;
  }
  if (last < line.length) {
    tokens.push({ kind: "plain", text: line.slice(last) });
  }
  return tokens;
}

export function tokenizeLine(line: string, language: string): SyntaxToken[] {
  if (!line) return [];
  const lang = (language || "text").toLowerCase();
  if (lang === "json") return tokenizeJson(line);
  if (lang === "python" || lang === "py") return tokenizePython(line);
  if (lang === "sql") return tokenizeSql(line);
  if (lang === "xml" || lang === "html" || lang === "svg") return tokenizeXml(line);
  if (lang === "css" || lang === "scss") return tokenizeCss(line);
  return [{ kind: "plain", text: line }];
}
