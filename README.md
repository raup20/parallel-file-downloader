# Parallel File Downloader

A Kotlin command-line program that downloads a file from a URL using HTTP byte range requests.

The program checks the file size, splits the file into smaller parts, downloads those parts in parallel, and writes them back into one output file.

## Requirements

- JDK 21
- Gradle wrapper is included
- Docker is only needed for manual testing with the Apache server from the task description

## Run

```powershell
.\gradlew.bat run --args="http://localhost:8080/localFile.txt downloaded.txt 5 4"
```

Arguments:

```text
<url> <output-file> [chunk-size-bytes] [parallelism]
```

Example:

```text
http://localhost:8080/localFile.txt downloaded.txt 5 4
```

This downloads `localFile.txt` into `downloaded.txt`, using chunks of 5 bytes and 4 parallel workers.

## Run tests

```powershell
.\gradlew.bat test
```

The tests start a small local HTTP server, download files in chunks, and check that the final downloaded file is the same as the original.

## Manual test with Docker

I tested the program using the Apache Docker server suggested in the task.

Example command:

```powershell
docker run --rm -p 8080:80 -v "C:\Users\raufi\Desktop\FileDownloader:/usr/local/apache2/htdocs/" httpd
```

Then the file can be opened at:

```text
http://localhost:8080/localFile.txt
```

## Implementation notes

The downloader:

1. Sends a `HEAD` request to get the file size.
2. Checks that the server supports byte range requests.
3. Splits the file into byte ranges.
4. Downloads the ranges in parallel.
5. Writes each downloaded chunk into the correct position in the output file.

## Limitations

- The server must provide `Content-Length`.
- The server must support `Accept-Ranges: bytes`.
- The program expects range requests to return `206 Partial Content`.