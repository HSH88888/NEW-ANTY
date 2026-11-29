@echo off
chcp 65001 >nul
setlocal
set "PYTHON=%LOCALAPPDATA%\Programs\Python\Python312\python.exe"
if not exist "%PYTHON%" set "PYTHON=python"
set "OLLAMA=%LOCALAPPDATA%\Programs\Ollama\ollama.exe"

echo [NEW-ANTY] Checking local Ollama server...
powershell -NoProfile -Command "try { Invoke-WebRequest -UseBasicParsing http://127.0.0.1:11434/api/tags -TimeoutSec 2 | Out-Null; exit 0 } catch { exit 1 }"
if errorlevel 1 (
    if exist "%OLLAMA%" (
        echo [NEW-ANTY] Starting Ollama server in background...
        start "" /B "%OLLAMA%" serve
        timeout /t 3 /nobreak >nul
    )
)

echo [NEW-ANTY] Starting PC Self-Improvement Simulator UI at http://127.0.0.1:8765 ...
"%PYTHON%" "%~dp0src\app.py" --port 8765 --model qwen2.5:1.5b
endlocal
