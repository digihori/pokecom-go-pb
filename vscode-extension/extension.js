const vscode = require('vscode');
const { spawn } = require('node:child_process');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const readline = require('node:readline');

function lcdText(hex) {
    const columns = Buffer.from(hex, 'hex');
    return Array.from({ length: 7 }, (_, row) =>
        Array.from({ length: 12 }, (_, cell) =>
            Array.from({ length: 5 }, (_, col) =>
                columns[cell * 5 + col] & (1 << row) ? '#' : '.').join('')
        ).join(' ')
    ).join('\n');
}

function activate(context) {
    const output = vscode.window.createOutputChannel('Pokecom PB LCD');
    const diagnostics = vscode.languages.createDiagnosticCollection('pokecom-pb');
    const location = vscode.window.createTextEditorDecorationType({ isWholeLine: true, border: '1px solid gray' });
    let active;

    function markLocation() {
        for (const editor of vscode.window.visibleTextEditors) {
            editor.setDecorations(location,
                editor.document === active?.document && editor.document.version === active.version && active.range
                    ? [active.range] : []);
        }
    }

    context.subscriptions.push(output, diagnostics, location,
        vscode.workspace.onDidChangeTextDocument(event => {
            if (event.contentChanges.length) diagnostics.delete(event.document.uri);
            markLocation();
        }),
        vscode.window.onDidChangeVisibleTextEditors(markLocation),
        { dispose: () => active?.child?.kill() },
        vscode.commands.registerCommand('pokecomPb.run', async () => {
            const document = vscode.window.activeTextEditor?.document;
            const executable = vscode.workspace.getConfiguration('pokecomPb').get('atelierExecutable');
            if (active) return vscode.window.showInformationMessage('PBプログラムを実行中です。');
            if (!document || document.uri.scheme !== 'file' || document.isDirty) {
                return vscode.window.showInformationMessage('保存済みのBASICソースを開いてください。');
            }
            if (!executable || !path.isAbsolute(executable)) {
                return vscode.window.showErrorMessage('設定 pokecomPb.atelierExecutable に実行ファイルの絶対パスを指定してください。');
            }
            const run = { document, version: document.version, problems: [] };
            const source = document.getText();
            active = run;
            let directory;
            const finish = async () => {
                if (active === run) active = undefined;
                markLocation();
                if (directory) await fs.rm(directory, { recursive: true, force: true });
            };
            try {
                directory = await fs.mkdtemp(path.join(os.tmpdir(), 'pb-atelier-'));
                const snapshot = path.join(directory, 'source.bas');
                await fs.writeFile(snapshot, source, 'utf8');
                diagnostics.delete(document.uri);
                output.clear();
                output.show(true);
                const child = run.child = spawn(executable, ['--editor-run', snapshot]);
                updateRun(child, run, output, diagnostics, markLocation);
                child.on('close', () => finish().catch(error => output.appendLine(error.message)));
            } catch (error) {
                await finish();
                vscode.window.showErrorMessage(error.message);
            }
        }),
        vscode.commands.registerCommand('pokecomPb.input', async () => {
            const run = active;
            const request = run?.request;
            if (!request) return vscode.window.showInformationMessage('INPUT待ちの実行がありません。');
            const value = await vscode.window.showInputBox({ prompt: `INPUT ${request.name}` });
            if (value !== undefined && active === run && run.request === request && !run.child.stdin.writableEnded) {
                const encoded = Buffer.from(value, 'utf8').toString('base64');
                run.child.stdin.write(`INPUT\t${request.id}\t${request.runId}\t${encoded}\n`);
            }
        }),
        vscode.commands.registerCommand('pokecomPb.stop', () => {
            if (active?.child && !active.child.stdin.writableEnded) active.child.stdin.write('STOP\n');
        })
    );
}

function updateRun(child, run, output, diagnostics, markLocation) {
    let lastLcd;
    child.on('error', error => output.appendLine(error.message));
    child.stdin.on('error', error => output.appendLine(error.message));
    child.stderr.setEncoding('utf8').on('data', text => output.append(text));
    const range = (start, end) => new vscode.Range(
        run.document.positionAt(Number(start)), run.document.positionAt(Number(end)));
    readline.createInterface({ input: child.stdout }).on('line', line => {
        const [kind, ...fields] = line.split('\t');
        if (kind === 'DIAGNOSTIC') {
            const [start, end, code, encoded] = fields;
            const message = Buffer.from(encoded, 'base64').toString('utf8');
            output.appendLine(`${code} ${message}`);
            if (run.document.version === run.version) {
                run.problems.push(new vscode.Diagnostic(range(start, end), message));
                diagnostics.set(run.document.uri, run.problems);
            }
        } else if (kind === 'STATE') {
            const [status, runId, id, name, start, end, lcd] = fields;
            if (id !== run.request?.id || runId !== run.request?.runId) {
                run.request = id ? { runId, id, name } : undefined;
                if (run.request) output.appendLine(`INPUT ${name}（コマンドで応答）`);
            }
            if (lcd !== lastLcd) {
                output.appendLine(lcdText(lcd));
                lastLcd = lcd;
            }
            run.range = status === 'RUNNING' && start !== '' ? range(start, end) : undefined;
            markLocation();
            if (status !== 'RUNNING') {
                output.appendLine(status);
                child.stdin.end();
            }
        } else {
            output.appendLine(line);
        }
    });
}

module.exports = { activate };
