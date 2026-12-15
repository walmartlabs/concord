# Forms

Example of using custom forms and organization form file storage.

Upload the logo to the target organization, then create the process:

```shell
./upload_logo.sh localhost:8001 my-organization
./run.sh localhost:8001 my-organization
```

`upload_logo.sh` uploads `forms/shared/logo.png` to the organization's public
form file storage. `run.sh` substitutes the organization name into the image
URL and omits the image from the process payload archive.
