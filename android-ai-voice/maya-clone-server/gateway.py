import asyncio
import io
import json
import os
import re
import secrets
import tempfile
from pathlib import Path
from typing import AsyncIterator

import httpx
import soundfile as sf
from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import StreamingResponse, JSONResponse

ENGINE_URL = os.environ.get("MAYA_ENGINE_URL", "http://maya-engine:8080").rstrip("/")
API_KEY = os.environ.get("CHATWORK_CLONE_API_KEY", "")
DATA_DIR = Path(os.environ.get("VOICE_DATA_DIR", "/data"))
VOICE_DIR = DATA_DIR / "voices"
MANIFEST = DATA_DIR / "voices.json"
MAX_UPLOAD_BYTES = 12 * 1024 * 1024
VOICE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$")
LANGUAGES = {"hi", "en", "gu"}

app = FastAPI(title="ChatWork Personal Voice Gateway", version="1.0.0")
client = httpx.AsyncClient(timeout=httpx.Timeout(180.0, connect=15.0))
voice_lock = asyncio.Lock()


def require_key(authorization: str | None = Header(default=None)):
    if not API_KEY:
        raise HTTPException(status_code=503, detail="Voice service is not configured.")
    expected = f"Bearer {API_KEY}"
    if authorization is None or not secrets.compare_digest(authorization, expected):
        raise HTTPException(status_code=401, detail="Unauthorized.")


def read_manifest() -> list[dict]:
    if not MANIFEST.exists():
        return []
    try:
        data = json.loads(MANIFEST.read_text("utf-8"))
        if not isinstance(data, list):
            raise ValueError("voice manifest must be a list")
        return data
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Voice registry is unreadable: {exc}")


def write_manifest(items: list[dict]) -> None:
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix="voices-", suffix=".json", dir=DATA_DIR)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            json.dump(items, handle, ensure_ascii=False, indent=2)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp_name, MANIFEST)
    finally:
        if os.path.exists(tmp_name):
            os.unlink(tmp_name)


@app.on_event("startup")
async def startup():
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    VOICE_DIR.mkdir(parents=True, exist_ok=True)
    if not MANIFEST.exists():
        write_manifest([])


@app.on_event("shutdown")
async def shutdown():
    await client.aclose()


@app.get("/health")
async def health(_: None = Depends(require_key)):
    try:
        response = await client.get(f"{ENGINE_URL}/health")
        return JSONResponse(status_code=response.status_code, content=response.json())
    except httpx.HTTPError:
        raise HTTPException(status_code=503, detail="Voice inference server is unavailable.")


@app.get("/v1/voices")
async def list_voices(_: None = Depends(require_key)):
    try:
        response = await client.get(f"{ENGINE_URL}/v1/voices")
        return JSONResponse(status_code=response.status_code, content=response.json())
    except httpx.HTTPError:
        raise HTTPException(status_code=503, detail="Voice inference server is unavailable.")


@app.post("/v1/voices", status_code=201)
async def register_voice(
    voice_id: str = Form(...),
    ref_text: str = Form(...),
    lang: str = Form(...),
    consent: bool = Form(...),
    ref_audio: UploadFile = File(...),
    _: None = Depends(require_key),
):
    if not consent:
        raise HTTPException(status_code=400, detail="Explicit voice-owner consent is required.")
    if not VOICE_ID.fullmatch(voice_id) or voice_id == "plain":
        raise HTTPException(status_code=400, detail="Invalid voice ID.")
    if lang not in LANGUAGES:
        raise HTTPException(status_code=400, detail="Reference language must be hi, en or gu.")
    transcript = ref_text.strip()
    if not transcript or len(transcript) > 1200:
        raise HTTPException(status_code=400, detail="Enter the exact transcript of the recording (1-1200 characters).")
    filename = (ref_audio.filename or "").lower()
    if not (filename.endswith(".wav") or filename.endswith(".flac")):
        raise HTTPException(status_code=415, detail="Upload a WAV or FLAC voice sample.")
    if ref_audio.content_type not in {"audio/wav", "audio/x-wav", "audio/flac", "audio/x-flac", "application/octet-stream"}:
        raise HTTPException(status_code=415, detail="Upload a WAV or FLAC voice sample.")
    audio = await ref_audio.read(MAX_UPLOAD_BYTES + 1)
    if not audio or len(audio) > MAX_UPLOAD_BYTES:
        raise HTTPException(status_code=413, detail="Voice sample is empty or exceeds the 12 MB limit.")
    try:
        info = sf.info(io.BytesIO(audio))
    except Exception:
        raise HTTPException(status_code=400, detail="Audio file is invalid. Use a valid WAV or FLAC recording.")
    if info.channels != 1 or info.samplerate < 16000 or not 3.0 <= info.duration <= 10.0:
        raise HTTPException(status_code=400, detail="Use a clean mono recording of 3-10 seconds at 16 kHz or higher.")

    async with voice_lock:
        items = read_manifest()
        if any(item.get("voice_id") == voice_id for item in items):
            raise HTTPException(status_code=409, detail="That saved voice ID already exists.")
        VOICE_DIR.mkdir(parents=True, exist_ok=True)
        suffix = ".flac" if filename.endswith(".flac") else ".wav"
        sample_path = VOICE_DIR / f"{voice_id}{suffix}"
        temp_path = sample_path.with_suffix(sample_path.suffix + ".tmp")
        temp_path.write_bytes(audio)
        try:
            response = await client.post(
                f"{ENGINE_URL}/v1/voices",
                data={"voice_id": voice_id, "ref_text": transcript, "lang": lang, "mode": "icl_spk"},
                files={"ref_audio": (sample_path.name, audio, ref_audio.content_type or "audio/wav")},
            )
            payload = response.json()
            if response.status_code >= 400:
                temp_path.unlink(missing_ok=True)
                return JSONResponse(status_code=response.status_code, content=payload)
            os.replace(temp_path, sample_path)
            items.append({
                "voice_id": voice_id,
                "ref_audio": str(Path("voices") / sample_path.name),
                "ref_text": transcript,
                "lang": lang,
                "mode": "icl_spk",
            })
            write_manifest(items)
            return JSONResponse(status_code=201, content=payload)
        except httpx.HTTPError:
            temp_path.unlink(missing_ok=True)
            sample_path.unlink(missing_ok=True)
            raise HTTPException(status_code=503, detail="Voice inference server is unavailable; enrollment was not completed.")
        except Exception:
            temp_path.unlink(missing_ok=True)
            sample_path.unlink(missing_ok=True)
            raise


@app.delete("/v1/voices/{voice_id}")
async def delete_voice(voice_id: str, _: None = Depends(require_key)):
    if not VOICE_ID.fullmatch(voice_id) or voice_id == "plain":
        raise HTTPException(status_code=400, detail="Invalid voice ID.")
    async with voice_lock:
        try:
            response = await client.delete(f"{ENGINE_URL}/v1/voices/{voice_id}")
            payload = response.json()
            if response.status_code >= 400:
                return JSONResponse(status_code=response.status_code, content=payload)
            items = read_manifest()
            removed = [item for item in items if item.get("voice_id") == voice_id]
            write_manifest([item for item in items if item.get("voice_id") != voice_id])
            for item in removed:
                path = (DATA_DIR / item.get("ref_audio", "")).resolve()
                if path.parent == VOICE_DIR.resolve():
                    path.unlink(missing_ok=True)
            return payload
        except httpx.HTTPError:
            raise HTTPException(status_code=503, detail="Voice inference server is unavailable; nothing was deleted locally.")


@app.post("/v1/audio/speech")
async def speech(payload: dict, _: None = Depends(require_key)):
    if payload.get("language") not in LANGUAGES:
        raise HTTPException(status_code=400, detail="Target language must be hi, en or gu.")
    if not payload.get("voice") or payload.get("voice") == "plain":
        raise HTTPException(status_code=400, detail="Select your saved personal voice ID.")

    try:
        upstream = await client.send(
            client.build_request("POST", f"{ENGINE_URL}/v1/audio/speech", json=payload),
            stream=True,
        )
    except httpx.HTTPError:
        raise HTTPException(status_code=503, detail="Voice inference server is unavailable.")
    if upstream.status_code >= 400:
        body = await upstream.aread()
        await upstream.aclose()
        try:
            detail = json.loads(body.decode("utf-8"))
        except Exception:
            detail = {"detail": "Voice synthesis failed."}
        return JSONResponse(status_code=upstream.status_code, content=detail)

    async def stream() -> AsyncIterator[bytes]:
        try:
            async for chunk in upstream.aiter_bytes():
                yield chunk
        finally:
            await upstream.aclose()

    headers = {"Cache-Control": "no-store"}
    for name in ("X-Sample-Rate", "X-Channels", "X-Encoding", "X-Maya3-Language", "X-Maya3-Voice", "X-Request-Id"):
        if name in upstream.headers:
            headers[name] = upstream.headers[name]
    return StreamingResponse(stream(), media_type=upstream.headers.get("content-type", "audio/wav"), headers=headers)
