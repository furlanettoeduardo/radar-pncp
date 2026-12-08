# us-east-1 for every resource: it is the region the free tier covers, and one region avoids
# cross-region transfer charges. Not a variable on purpose. See docs/adr/0011-aws-region-us-east-1.md.
provider "aws" {
  region = "us-east-1"

  default_tags {
    tags = {
      Project   = "radar-pncp"
      ManagedBy = "terraform"
    }
  }
}
