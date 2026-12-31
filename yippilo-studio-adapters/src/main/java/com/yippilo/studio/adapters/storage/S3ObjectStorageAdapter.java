package com.yippilo.studio.adapters.storage;

import com.yippilo.studio.application.media.port.ObjectStorageException;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import java.io.InputStream;
import java.net.URI;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.List;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

/**
 * S3-compatible object storage adapter (SeaweedFS in the local stack; any S3 gateway in hosted
 * deployments). Objects are streamed with a computed SHA-256 checksum, presigned URLs are signed
 * against the browser-reachable public endpoint, and credentials never appear in errors or logs.
 */
public class S3ObjectStorageAdapter implements ObjectStoragePort {

  private final S3Client client;
  private final S3Presigner presigner;
  private final S3Presigner internalPresigner;
  private final String bucket;
  private final Object bucketLock = new Object();
  private volatile boolean bucketReady;

  public S3ObjectStorageAdapter(S3StorageSettings settings) {
    this(settings, buildClient(settings), buildPresigner(settings, settings.publicEndpoint()));
  }

  S3ObjectStorageAdapter(S3StorageSettings settings, S3Client client, S3Presigner presigner) {
    this.bucket = settings.bucket();
    this.client = client;
    this.presigner = presigner;
    this.internalPresigner = buildPresigner(settings, settings.endpoint());
  }

  private static S3Client buildClient(S3StorageSettings settings) {
    return S3Client.builder()
        .endpointOverride(URI.create(settings.endpoint()))
        .region(Region.of(settings.region()))
        .credentialsProvider(credentials(settings))
        .serviceConfiguration(serviceConfiguration(settings))
        .httpClientBuilder(UrlConnectionHttpClient.builder())
        .build();
  }

  private static S3Presigner buildPresigner(S3StorageSettings settings, String endpoint) {
    return S3Presigner.builder()
        .endpointOverride(URI.create(endpoint))
        .region(Region.of(settings.region()))
        .credentialsProvider(credentials(settings))
        .serviceConfiguration(serviceConfiguration(settings))
        .build();
  }

  private static StaticCredentialsProvider credentials(S3StorageSettings settings) {
    return StaticCredentialsProvider.create(
        AwsBasicCredentials.create(settings.accessKey(), settings.secretKey()));
  }

  private static S3Configuration serviceConfiguration(S3StorageSettings settings) {
    return S3Configuration.builder().pathStyleAccessEnabled(settings.pathStyleAccess()).build();
  }

  @Override
  public StoredObject put(
      String objectKey, InputStream content, long contentLength, String contentType) {
    requireKey(objectKey);
    if (content == null) {
      throw new ObjectStorageException("Object content stream is required.");
    }
    if (contentLength < 0) {
      throw new ObjectStorageException("Content length must be >= 0.");
    }
    ensureBucket();
    MessageDigest digest = sha256();
    PutObjectRequest request =
        PutObjectRequest.builder()
            .bucket(bucket)
            .key(objectKey)
            .contentType(contentType)
            .contentLength(contentLength)
            .build();
    try {
      client.putObject(
          request,
          RequestBody.fromInputStream(new DigestInputStream(content, digest), contentLength));
    } catch (SdkException exception) {
      throw new ObjectStorageException("Failed to store the object in object storage.", exception);
    }
    return new StoredObject(objectKey, contentLength, toHex(digest.digest()), contentType);
  }

  @Override
  public byte[] get(String objectKey) {
    requireKey(objectKey);
    try {
      return client
          .getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(objectKey).build())
          .asByteArray();
    } catch (NoSuchKeyException exception) {
      throw new ObjectStorageException("Object not found in object storage.", exception);
    } catch (SdkException exception) {
      throw new ObjectStorageException("Failed to read the object from object storage.", exception);
    }
  }

  @Override
  public InputStream openStream(String objectKey) {
    requireKey(objectKey);
    try {
      return client.getObject(GetObjectRequest.builder().bucket(bucket).key(objectKey).build());
    } catch (NoSuchKeyException exception) {
      throw new ObjectStorageException("Object not found in object storage.", exception);
    } catch (SdkException exception) {
      throw new ObjectStorageException("Failed to open the object stream.", exception);
    }
  }

  @Override
  public URI presignedGetUrl(String objectKey, Duration ttl) {
    return presign(presigner, objectKey, ttl);
  }

  @Override
  public URI presignedInternalGetUrl(String objectKey, Duration ttl) {
    return presign(internalPresigner, objectKey, ttl);
  }

  private URI presign(S3Presigner signer, String objectKey, Duration ttl) {
    requireKey(objectKey);
    Duration effectiveTtl =
        ttl == null || ttl.isZero() || ttl.isNegative() ? Duration.ofMinutes(5) : ttl;
    try {
      GetObjectPresignRequest request =
          GetObjectPresignRequest.builder()
              .signatureDuration(effectiveTtl)
              .getObjectRequest(GetObjectRequest.builder().bucket(bucket).key(objectKey).build())
              .build();
      PresignedGetObjectRequest presigned = signer.presignGetObject(request);
      return URI.create(presigned.url().toString());
    } catch (SdkException | IllegalArgumentException exception) {
      throw new ObjectStorageException("Failed to sign an object download URL.", exception);
    }
  }

  @Override
  public void delete(String objectKey) {
    requireKey(objectKey);
    try {
      client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build());
    } catch (SdkException exception) {
      throw new ObjectStorageException(
          "Failed to delete the object from object storage.", exception);
    }
  }

  @Override
  public int deletePrefix(String prefix) {
    if (prefix == null || prefix.isBlank()) {
      return 0;
    }
    int deleted = 0;
    try {
      String continuation = null;
      do {
        ListObjectsV2Response page =
            client.listObjectsV2(
                ListObjectsV2Request.builder()
                    .bucket(bucket)
                    .prefix(prefix.trim())
                    .continuationToken(continuation)
                    .build());
        List<ObjectIdentifier> keys =
            page.contents().stream()
                .map(object -> ObjectIdentifier.builder().key(object.key()).build())
                .toList();
        if (!keys.isEmpty()) {
          client.deleteObjects(
              DeleteObjectsRequest.builder()
                  .bucket(bucket)
                  .delete(Delete.builder().objects(keys).build())
                  .build());
          deleted += keys.size();
        }
        continuation =
            Boolean.TRUE.equals(page.isTruncated()) ? page.nextContinuationToken() : null;
      } while (continuation != null);
    } catch (SdkException exception) {
      throw new ObjectStorageException("Failed to delete objects by prefix.", exception);
    }
    return deleted;
  }

  @Override
  public boolean exists(String objectKey) {
    requireKey(objectKey);
    try {
      client.headObject(HeadObjectRequest.builder().bucket(bucket).key(objectKey).build());
      return true;
    } catch (NoSuchKeyException exception) {
      return false;
    } catch (S3Exception exception) {
      if (exception.statusCode() == 404) {
        return false;
      }
      throw new ObjectStorageException("Failed to check object existence.", exception);
    } catch (SdkException exception) {
      throw new ObjectStorageException("Failed to check object existence.", exception);
    }
  }

  @Override
  public long size(String objectKey) {
    requireKey(objectKey);
    try {
      return client
          .headObject(HeadObjectRequest.builder().bucket(bucket).key(objectKey).build())
          .contentLength();
    } catch (NoSuchKeyException exception) {
      throw new ObjectStorageException("Object not found in object storage.", exception);
    } catch (SdkException exception) {
      throw new ObjectStorageException("Failed to read the object size.", exception);
    }
  }

  private void ensureBucket() {
    if (bucketReady) {
      return;
    }
    synchronized (bucketLock) {
      if (bucketReady) {
        return;
      }
      try {
        try {
          client.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
        } catch (NoSuchBucketException missing) {
          createBucket();
        } catch (S3Exception exception) {
          if (exception.statusCode() == 404) {
            createBucket();
          } else {
            throw exception;
          }
        }
      } catch (SdkException exception) {
        throw new ObjectStorageException("Object storage bucket is unavailable.", exception);
      }
      bucketReady = true;
    }
  }

  private void createBucket() {
    try {
      client.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
    } catch (S3Exception exception) {
      if (exception.statusCode() != 409) {
        throw exception;
      }
    }
  }

  private static void requireKey(String objectKey) {
    if (objectKey == null
        || objectKey.isBlank()
        || objectKey.startsWith("/")
        || objectKey.contains("..")) {
      throw new ObjectStorageException("Invalid object key.");
    }
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }

  private static String toHex(byte[] bytes) {
    StringBuilder builder = new StringBuilder(bytes.length * 2);
    for (byte value : bytes) {
      builder.append(String.format("%02x", value));
    }
    return builder.toString();
  }
}
