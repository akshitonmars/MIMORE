/**
 * Lightweight zero-dependency multipart/form-data parser for Node Buffers.
 */
export function parseMultipartFormData(buffer, contentTypeHeader) {
  const ct = String(contentTypeHeader || '');
  const boundaryMatch = ct.match(/boundary=(?:"([^"]+)"|([^;\s]+))/i);
  if (!boundaryMatch) {
    throw new Error('Missing multipart boundary in Content-Type');
  }
  const boundary = boundaryMatch[1] || boundaryMatch[2];
  const boundaryBuf = Buffer.from(`--${boundary}`);
  const headerSep = Buffer.from('\r\n\r\n');

  const fields = {};
  const files = {};

  let cursor = buffer.indexOf(boundaryBuf);
  while (cursor !== -1) {
    const partStart = cursor + boundaryBuf.length;
    if (buffer.slice(partStart, partStart + 2).toString() === '--') break;

    const nextBoundary = buffer.indexOf(boundaryBuf, partStart);
    if (nextBoundary === -1) break;

    // Trim leading CRLF after boundary and trailing CRLF before next boundary
    let sliceStart = partStart;
    if (buffer[sliceStart] === 0x0d && buffer[sliceStart + 1] === 0x0a) {
      sliceStart += 2;
    }
    let sliceEnd = nextBoundary;
    if (sliceEnd >= 2 && buffer[sliceEnd - 2] === 0x0d && buffer[sliceEnd - 1] === 0x0a) {
      sliceEnd -= 2;
    }

    const part = buffer.slice(sliceStart, sliceEnd);
    const sepIdx = part.indexOf(headerSep);
    if (sepIdx !== -1) {
      const headersText = part.slice(0, sepIdx).toString('utf8');
      const bodyBuf = part.slice(sepIdx + 4);

      const dispMatch = headersText.match(/content-disposition:\s*form-data;\s*([^\r\n]+)/i);
      if (dispMatch) {
        const nameMatch = dispMatch[1].match(/name="([^"]+)"/i);
        const fileMatch = dispMatch[1].match(/filename="([^"]*)"/i);
        const typeMatch = headersText.match(/content-type:\s*([^\r\n;]+)/i);

        if (nameMatch) {
          const fieldName = nameMatch[1];
          if (fileMatch) {
            files[fieldName] = {
              filename: fileMatch[1] || 'audio.wav',
              mimeType: (typeMatch ? typeMatch[1].trim() : 'audio/wav').toLowerCase(),
              data: bodyBuf,
            };
          } else {
            fields[fieldName] = bodyBuf.toString('utf8').trim();
          }
        }
      }
    }

    cursor = nextBoundary;
  }

  return { fields, files };
}
